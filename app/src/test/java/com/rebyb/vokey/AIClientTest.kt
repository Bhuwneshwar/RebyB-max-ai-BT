package com.rebyb.vokey

import com.rebyb.vokey.ai.AIClient
import com.rebyb.vokey.ai.AIMessage
import com.rebyb.vokey.ai.AIProvider
import com.rebyb.vokey.ai.AIRequestConfig
import com.rebyb.vokey.ai.AIResult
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
}
