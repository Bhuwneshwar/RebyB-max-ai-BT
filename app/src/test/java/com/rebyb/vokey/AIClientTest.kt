package com.rebyb.vokey

import com.rebyb.vokey.ai.AIClient
import com.rebyb.vokey.ai.AIMessage
import com.rebyb.vokey.ai.AIProvider
import com.rebyb.vokey.ai.AIRequestConfig
import com.rebyb.vokey.ai.AIResult
import com.rebyb.vokey.ai.AIToolCall
import com.rebyb.vokey.ai.AIToolExecutor
import com.rebyb.vokey.ai.AIToolSchema
import com.rebyb.vokey.ui.AiProviderType
import com.rebyb.vokey.ui.AssistantSettings
import com.rebyb.vokey.ui.ConversationMessage
import com.rebyb.vokey.ui.MessageRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AIClientTest {

    @Test
    fun missingApiKeyReturnsValidationFailureWithoutCallingProvider() = runBlocking {
        var providerCalled = false
        val spyProvider = object : AIProvider {
            override suspend fun streamChat(
                config: AIRequestConfig,
                messages: List<AIMessage>,
                onChunk: (String) -> Unit
            ): AIResult {
                providerCalled = true
                return AIResult.Success("should not reach")
            }
        }
        val client = AIClient(openAiProvider = spyProvider, geminiNativeProvider = spyProvider)
        val settings = AssistantSettings(
            aiProvider = AiProviderType.OPENAI_COMPATIBLE,
            aiApiKey = ""
        )

        val result = client.generateReply(settings, emptyList(), "Hello") {}
        assertTrue(result is AIResult.Failure)
        assertEquals(false, providerCalled)
    }

    @Test
    fun retriesTransientFailureAndRoutesNativeGeminiEndpoint() = runBlocking {
        var attempts = 0
        val fakeGemini = object : AIProvider {
            override suspend fun streamChat(
                config: AIRequestConfig,
                messages: List<AIMessage>,
                onChunk: (String) -> Unit
            ): AIResult {
                attempts++
                return if (attempts == 1) {
                    AIResult.Failure("Server busy", retryable = true, statusCode = 503)
                } else {
                    onChunk("Haan boss!")
                    AIResult.Success("Haan boss!")
                }
            }
        }
        val unusedOpenAi = object : AIProvider {
            override suspend fun streamChat(
                config: AIRequestConfig,
                messages: List<AIMessage>,
                onChunk: (String) -> Unit
            ): AIResult = AIResult.Failure("Wrong provider selected", retryable = false)
        }

        val client = AIClient(openAiProvider = unusedOpenAi, geminiNativeProvider = fakeGemini)
        val settings = AssistantSettings(
            aiProvider = AiProviderType.CUSTOM,
            aiEndpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            aiApiKey = "test-key",
            aiModel = "gemini-2.5-flash"
        )
        val history = listOf(
            ConversationMessage("1", MessageRole.USER, "Hi", 1000L),
            ConversationMessage("2", MessageRole.ASSISTANT, "Namaste Boss!", 2000L)
        )

        val chunks = mutableListOf<String>()
        val result = client.generateReply(settings, history, "Kaise ho?") { chunks.add(it) }

        assertTrue(result is AIResult.Success)
        assertEquals("Haan boss!", (result as AIResult.Success).text)
        assertEquals(2, attempts)
        assertEquals(listOf("Haan boss!"), chunks)
    }

    @Test
    fun customSystemPromptTemperatureContextLimitAndToolRoundTripWork() = runBlocking {
        var capturedConfig: AIRequestConfig? = null
        var callCount = 0
        var lastMessages: List<AIMessage> = emptyList()

        val fakeToolExecutor = object : AIToolExecutor {
            override fun availableTools(settings: AssistantSettings): List<AIToolSchema> = listOf(
                AIToolSchema(
                    name = "get_current_datetime",
                    description = "Get time",
                    parametersJsonString = """{"type":"object"}"""
                )
            )

            override fun execute(name: String, argumentsJson: String): String {
                assertEquals("get_current_datetime", name)
                return """{"datetime":"17 Dec 2026, 03:30 PM"}"""
            }
        }

        val fakeOpenAi = object : AIProvider {
            override suspend fun streamChat(
                config: AIRequestConfig,
                messages: List<AIMessage>,
                onChunk: (String) -> Unit
            ): AIResult {
                capturedConfig = config
                lastMessages = messages
                callCount++
                return if (callCount == 1) {
                    AIResult.ToolCalls(
                        listOf(AIToolCall(id = "tc_1", name = "get_current_datetime", argumentsJson = "{}"))
                    )
                } else {
                    onChunk("Boss, abhi 3:30 PM baje hain.")
                    AIResult.Success("Boss, abhi 3:30 PM baje hain.")
                }
            }
        }

        val client = AIClient(
            openAiProvider = fakeOpenAi,
            geminiNativeProvider = fakeOpenAi,
            toolExecutor = fakeToolExecutor
        )

        val longHistory = (1..10).map { i ->
            ConversationMessage("$i", MessageRole.USER, "Msg $i", i * 1000L)
        }
        val settings = AssistantSettings(
            aiProvider = AiProviderType.OPENAI_COMPATIBLE,
            aiApiKey = "test-key",
            customSystemPrompt = "Be ultra concise.",
            aiTemperature = 0.35f,
            maxContextTurns = 4,
            enableAiTools = true
        )

        val result = client.generateReply(settings, longHistory, "Time kya hua?") {}

        assertTrue(result is AIResult.Success)
        assertEquals("Boss, abhi 3:30 PM baje hain.", (result as AIResult.Success).text)
        assertEquals(2, callCount)
        assertTrue(capturedConfig?.systemPrompt?.startsWith("Be ultra concise.") == true)
        assertEquals(0.35f, capturedConfig?.temperature)
        // 1 system + 4 history + 1 current user + 1 assistant tool_call + 1 tool result = 8 messages
        assertEquals(8, lastMessages.size)
        assertEquals("tool", lastMessages.last().role)
    }

    @Test
    fun fallsBackWithoutToolsWhenEndpointRejectsToolSchemaWithHttp400() = runBlocking {
        var calls = 0
        val fakeToolExecutor = object : AIToolExecutor {
            override fun availableTools(settings: AssistantSettings): List<AIToolSchema> = listOf(
                AIToolSchema("get_current_datetime", "Get time", """{"type":"object"}""")
            )
            override fun execute(name: String, argumentsJson: String): String = "{}"
        }
        val provider = object : AIProvider {
            override suspend fun streamChat(
                config: AIRequestConfig,
                messages: List<AIMessage>,
                onChunk: (String) -> Unit
            ): AIResult {
                calls++
                return if (config.tools.isNotEmpty()) {
                    AIResult.Failure("tools not supported", retryable = false, statusCode = 400)
                } else {
                    AIResult.Success("Fallback reply ok")
                }
            }
        }

        val client = AIClient(
            openAiProvider = provider,
            geminiNativeProvider = provider,
            toolExecutor = fakeToolExecutor
        )
        val settings = AssistantSettings(
            aiProvider = AiProviderType.OPENAI_COMPATIBLE,
            aiApiKey = "test-key",
            enableAiTools = true
        )

        val result = client.generateReply(settings, emptyList(), "Hello") {}
        assertTrue(result is AIResult.Success)
        assertEquals("Fallback reply ok", (result as AIResult.Success).text)
        assertEquals(2, calls)
    }
}
