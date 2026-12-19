package com.rebyb.vokey.ai

import com.rebyb.vokey.ui.AiProviderType
import com.rebyb.vokey.ui.AssistantLanguage
import com.rebyb.vokey.ui.AssistantSettings
import com.rebyb.vokey.ui.ConversationMessage
import com.rebyb.vokey.ui.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Modular AI client managing provider selection, custom system prompts,
 * long-term memory injection, function-calling tool loops, context history,
 * streaming callbacks, and bounded retries for transient errors.
 */
class AIClient(
    private val openAiProvider: AIProvider = OpenAICompatibleProvider(),
    private val geminiNativeProvider: AIProvider = GeminiNativeProvider(),
    private val memoryManager: MemoryManager? = null,
    private val toolExecutor: AIToolExecutor? = null,
    private val personaManager: PersonaManager? = null
) {

    /**
     * Streams a conversational reply using the user's configured provider,
     * system prompt, long-term memory, active tools, and recent conversation history.
     */
    suspend fun generateReply(
        settings: AssistantSettings,
        history: List<ConversationMessage>,
        userInput: String,
        onChunk: (String) -> Unit
    ): AIResult = withContext(Dispatchers.IO) {
        val validationError = validateSettings(settings)
        if (validationError != null) {
            return@withContext AIResult.Failure(validationError, retryable = false)
        }

        val initialConfig = buildConfig(settings, includeTools = true)
        val conversationMessages = buildMessages(initialConfig, settings, history, userInput).toMutableList()
        val provider = selectProvider(initialConfig)

        var activeConfig = initialConfig
        var round = 0

        while (round <= MAX_TOOL_ROUNDS) {
            var result = executeWithRetry(provider, activeConfig, conversationMessages, onChunk)

            // Fallback once without tools if an older/custom endpoint rejects tool schema with HTTP 400
            if (result is AIResult.Failure &&
                result.statusCode == 400 &&
                activeConfig.tools.isNotEmpty()
            ) {
                activeConfig = activeConfig.copy(tools = emptyList())
                result = executeWithRetry(provider, activeConfig, conversationMessages, onChunk)
            }

            when (result) {
                is AIResult.Success,
                is AIResult.Failure -> return@withContext result

                is AIResult.ToolCalls -> {
                    if (toolExecutor == null || round == MAX_TOOL_ROUNDS) {
                        val fallbackText = result.partialText.ifBlank {
                            "Boss, maine tool action process kiya hai."
                        }
                        return@withContext AIResult.Success(fallbackText)
                    }

                    conversationMessages.add(
                        AIMessage(
                            role = "assistant",
                            content = result.partialText,
                            toolCalls = result.calls
                        )
                    )
                    result.calls.forEach { call ->
                        val toolOutput = runCatching {
                            toolExecutor.execute(call.name, call.argumentsJson)
                        }.getOrElse { ex ->
                            "{\"error\":\"${ex.message ?: "tool execution failed"}\"}"
                        }
                        conversationMessages.add(
                            AIMessage(
                                role = "tool",
                                content = toolOutput,
                                toolCallId = call.id,
                                toolName = call.name
                            )
                        )
                    }
                    round++
                }
            }
        }

        AIResult.Failure("Tool execution limit reached.", retryable = false)
    }

    /**
     * Sends a tiny verification prompt to test the configured AI endpoint and API key.
     */
    suspend fun testConnection(settings: AssistantSettings): AIResult = withContext(Dispatchers.IO) {
        val validationError = validateSettings(settings)
        if (validationError != null) {
            return@withContext AIResult.Failure(validationError, retryable = false)
        }

        val config = buildConfig(settings, includeTools = false)
        val provider = selectProvider(config)
        val probeMessages = listOf(
            AIMessage("system", config.systemPrompt),
            AIMessage("user", "Say 'Namaste Boss, main ready hoon!' in one short sentence.")
        )

        provider.streamChat(config, probeMessages) { }
    }

    private suspend fun executeWithRetry(
        provider: AIProvider,
        config: AIRequestConfig,
        messages: List<AIMessage>,
        onChunk: (String) -> Unit
    ): AIResult {
        var attempt = 0
        var lastFailure = AIResult.Failure("AI request fail hua.", retryable = false)

        while (attempt <= MAX_RETRIES) {
            var emittedAnyChunk = false
            val result = provider.streamChat(config, messages) { chunk ->
                emittedAnyChunk = true
                onChunk(chunk)
            }

            if (result is AIResult.Success || result is AIResult.ToolCalls) {
                return result
            }

            lastFailure = result as AIResult.Failure
            if (!lastFailure.retryable || emittedAnyChunk || attempt == MAX_RETRIES) {
                return lastFailure
            }

            val backoffMs = INITIAL_RETRY_DELAY_MS * (attempt + 1)
            delay(backoffMs)
            attempt++
        }
        return lastFailure
    }

    private fun selectProvider(config: AIRequestConfig): AIProvider {
        val lowerEndpoint = config.endpoint.lowercase()
        return if (lowerEndpoint.contains(":generatecontent") ||
            lowerEndpoint.contains(":streamgeneratecontent")
        ) {
            geminiNativeProvider
        } else {
            openAiProvider
        }
    }

    private fun buildConfig(
        settings: AssistantSettings,
        includeTools: Boolean
    ): AIRequestConfig {
        val activePersona = personaManager?.activePersona()
        val customExtra = settings.customSystemPrompt.trim()
        val basePrompt = if (activePersona != null) {
            buildString {
                append("[Active Persona: ").append(activePersona.name).append("]\n")
                append(activePersona.systemPrompt)
                if (customExtra.isNotEmpty()) {
                    append("\n\nAdditional Boss Instructions:\n")
                    append(customExtra)
                }
            }
        } else {
            customExtra.ifEmpty { AIRequestConfig.DEFAULT_SYSTEM_PROMPT }
        }

        val languageInstruction = when (settings.language) {
            AssistantLanguage.HINGLISH ->
                "Reply naturally in conversational Hinglish (mix of everyday Hindi and English). Do not use markdown formatting or bullet symbols since your answer will be spoken aloud."
            AssistantLanguage.HINDI ->
                "Reply naturally in conversational Hindi. Do not use markdown formatting or bullet symbols since your answer will be spoken aloud."
            AssistantLanguage.ENGLISH ->
                "Reply naturally in concise Indian English while warmly addressing the user as Boss. Avoid markdown formatting since your answer will be spoken aloud."
        }

        val memoryBlock = if (settings.enableAiMemory) {
            memoryManager?.buildMemoryPromptBlock().orEmpty()
        } else {
            ""
        }

        val tools = if (includeTools && settings.enableAiTools) {
            toolExecutor?.availableTools(settings).orEmpty()
        } else {
            emptyList()
        }

        val fullSystemPrompt = buildString {
            append(basePrompt)
            append("\n")
            append(languageInstruction)
            if (memoryBlock.isNotBlank()) {
                append("\n\n")
                append(memoryBlock)
            }
            if (tools.isNotEmpty()) {
                append("\n\nUse available tools only when helpful to answer accurately or fulfill Boss's request.")
            }
        }

        return AIRequestConfig(
            providerType = settings.aiProvider,
            endpoint = settings.aiEndpoint.trim(),
            apiKey = settings.aiApiKey.trim(),
            model = settings.aiModel.trim(),
            language = settings.language,
            systemPrompt = fullSystemPrompt,
            temperature = settings.aiTemperature.coerceIn(0.0f, 1.5f),
            tools = tools
        )
    }

    private fun buildMessages(
        config: AIRequestConfig,
        settings: AssistantSettings,
        history: List<ConversationMessage>,
        userInput: String
    ): List<AIMessage> {
        val limit = settings.maxContextTurns.coerceIn(4, 30)
        val contextTurns = history
            .takeLast(limit)
            .map { msg ->
                AIMessage(
                    role = if (msg.role == MessageRole.USER) "user" else "assistant",
                    content = msg.text
                )
            }
            .toMutableList()

        val trimmedInput = userInput.trim()
        if (contextTurns.lastOrNull()?.let { it.role == "user" && it.content == trimmedInput } != true) {
            contextTurns.add(AIMessage("user", trimmedInput))
        }

        return buildList {
            add(AIMessage("system", config.systemPrompt))
            addAll(contextTurns)
        }
    }

    private fun validateSettings(settings: AssistantSettings): String? {
        val endpoint = settings.aiEndpoint.trim()
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            return "Boss, AI endpoint URL valid nahi hai. Settings check karein."
        }
        if (settings.aiModel.isBlank()) {
            return "Boss, AI model name empty hai. Settings mein model set karein."
        }
        if (settings.aiApiKey.isBlank() && settings.aiProvider != AiProviderType.CUSTOM) {
            return "Boss, AI API key set nahi hai. Kripya Settings mein apni API key dalein."
        }
        return null
    }

    companion object {
        private const val MAX_RETRIES = 2
        private const val MAX_TOOL_ROUNDS = 6
        private const val INITIAL_RETRY_DELAY_MS = 650L
    }
}
