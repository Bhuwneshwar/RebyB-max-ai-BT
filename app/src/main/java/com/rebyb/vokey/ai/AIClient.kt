package com.rebyb.vokey.ai

import com.rebyb.vokey.ui.AssistantLanguage
import com.rebyb.vokey.ui.AssistantSettings
import com.rebyb.vokey.ui.ConversationMessage
import com.rebyb.vokey.ui.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Modular AI client managing provider selection, conversation context assembly,
 * streaming callbacks, and bounded retries for transient errors.
 */
class AIClient(
    private val openAiProvider: AIProvider = OpenAICompatibleProvider(),
    private val geminiNativeProvider: AIProvider = GeminiNativeProvider()
) {

    /**
     * Streams a conversational reply using the user's configured provider, endpoint,
     * model, API key, and recent conversation history.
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

        val config = buildConfig(settings)
        val messages = buildMessages(config, history, userInput)
        val provider = selectProvider(config)

        executeWithRetry(provider, config, messages, onChunk)
    }

    /**
     * Sends a tiny verification prompt to test the configured AI endpoint and API key.
     */
    suspend fun testConnection(settings: AssistantSettings): AIResult = withContext(Dispatchers.IO) {
        val validationError = validateSettings(settings)
        if (validationError != null) {
            return@withContext AIResult.Failure(validationError, retryable = false)
        }

        val config = buildConfig(settings)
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

            if (result is AIResult.Success) {
                return result
            }

            lastFailure = result as AIResult.Failure
            // Avoid duplicating partial speech if chunks already streamed before failure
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

    private fun buildConfig(settings: AssistantSettings): AIRequestConfig {
        val languageInstruction = when (settings.language) {
            AssistantLanguage.HINGLISH ->
                "Reply naturally in conversational Hinglish (mix of everyday Hindi and English). Do not use markdown formatting or bullet symbols since your answer will be spoken aloud."
            AssistantLanguage.HINDI ->
                "Reply naturally in conversational Hindi. Do not use markdown formatting or bullet symbols since your answer will be spoken aloud."
            AssistantLanguage.ENGLISH ->
                "Reply naturally in concise Indian English while warmly addressing the user as Boss. Avoid markdown formatting since your answer will be spoken aloud."
        }
        return AIRequestConfig(
            providerType = settings.aiProvider,
            endpoint = settings.aiEndpoint.trim(),
            apiKey = settings.aiApiKey.trim(),
            model = settings.aiModel.trim(),
            language = settings.language,
            systemPrompt = "${AIRequestConfig.DEFAULT_SYSTEM_PROMPT} $languageInstruction"
        )
    }

    private fun buildMessages(
        config: AIRequestConfig,
        history: List<ConversationMessage>,
        userInput: String
    ): List<AIMessage> {
        val contextTurns = history
            .takeLast(MAX_CONTEXT_TURNS)
            .map { msg ->
                AIMessage(
                    role = if (msg.role == MessageRole.USER) "user" else "assistant",
                    content = msg.text
                )
            }
            .toMutableList()

        // Ensure the current user prompt is included once at the end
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
        if (settings.aiApiKey.isBlank() && settings.aiProvider != com.rebyb.vokey.ui.AiProviderType.CUSTOM) {
            return "Boss, AI API key set nahi hai. Kripya Settings mein apni API key dalein."
        }
        return null
    }

    companion object {
        private const val MAX_RETRIES = 2
        private const val INITIAL_RETRY_DELAY_MS = 650L
        private const val MAX_CONTEXT_TURNS = 14
    }
}
