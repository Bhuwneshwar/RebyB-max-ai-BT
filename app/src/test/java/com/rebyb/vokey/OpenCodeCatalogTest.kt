package com.rebyb.vokey

import com.rebyb.vokey.ai.RemoteModelParser
import com.rebyb.vokey.ui.AiProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeCatalogTest {

    @Test
    fun resolvesModelsUrlAndNormalizesOpenCodeModelIds() {
        assertEquals(
            RemoteModelParser.OPENCODE_MODELS_URL,
            RemoteModelParser.resolveModelsUrl(AiProviderType.OPENCODE, AiProviderType.OPENCODE.defaultEndpoint)
        )
        assertEquals(
            "https://api.groq.com/openai/v1/models",
            RemoteModelParser.resolveModelsUrl(AiProviderType.GROQ, AiProviderType.GROQ.defaultEndpoint)
        )
        assertEquals(
            "https://openrouter.ai/api/v1/models",
            RemoteModelParser.resolveModelsUrl(AiProviderType.OPENROUTER, AiProviderType.OPENROUTER.defaultEndpoint)
        )

        assertEquals("big-pickle", RemoteModelParser.normalizeModelId("opencode/big-pickle"))
        assertEquals("mimo-v2.6-flash-free", RemoteModelParser.normalizeModelId("mimo-v2.6-flash-free"))
    }

    @Test
    fun parsesOpenCodeZenCatalogWithFreeToolsAndApiCompatibility() {
        val sampleJson = """
            {
              "object": "list",
              "data": [
                {
                  "id": "claude-haiku-4-5",
                  "name": "Claude Haiku 4.5",
                  "capabilities": {"tools": {"supported": true}},
                  "cost": {"text": {"input": {"price": 1.0}}},
                  "api": {"messages": {"base_url": "https://opencode.ai/zen/v1"}},
                  "recommended_api": "messages"
                },
                {
                  "id": "subq-savant-1.4-free",
                  "name": "SubQ Savant 1.4 Free",
                  "capabilities": {"tools": {"supported": true}},
                  "cost": {"text": {"input": {"price": 0}}},
                  "api": {"responses": {"base_url": "https://opencode.ai/zen/v1"}},
                  "recommended_api": "responses"
                },
                {
                  "id": "big-pickle",
                  "name": "Big Pickle",
                  "description": "Reasoning model",
                  "capabilities": {"tools": {"supported": true}},
                  "cost": {"text": {"input": {"price": 0}}},
                  "api": {"chat-completions": {"base_url": "https://opencode.ai/inference/openai/v1"}},
                  "recommended_api": "chat-completions"
                }
              ]
            }
        """.trimIndent()

        val result = RemoteModelParser.parseModelsJson(
            rawJson = sampleJson,
            providerType = AiProviderType.OPENCODE,
            fallbackEndpoint = AiProviderType.OPENCODE.defaultEndpoint
        )
        assertTrue(result.isSuccess)
        val models = result.getOrThrow()
        assertEquals(3, models.size)

        // Chat-compatible + free sorted first
        val first = models[0]
        assertEquals("big-pickle", first.id)
        assertTrue(first.isFree)
        assertTrue(first.supportsTools)
        assertTrue(first.isChatCompletionsCompatible)
        assertEquals("https://opencode.ai/inference/openai/v1/chat/completions", first.chatCompletionsEndpoint)

        val responsesFree = models.first { it.id == "subq-savant-1.4-free" }
        assertTrue(responsesFree.isFree)
        assertFalse(responsesFree.isChatCompletionsCompatible)

        val claudePaid = models.first { it.id == "claude-haiku-4-5" }
        assertFalse(claudePaid.isFree)
        assertFalse(claudePaid.isChatCompletionsCompatible)
    }
}
