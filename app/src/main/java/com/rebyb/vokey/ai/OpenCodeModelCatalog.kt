package com.rebyb.vokey.ai

import com.rebyb.vokey.ui.AiProviderType
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

data class RemoteModelOption(
    val id: String,
    val displayName: String,
    val isFree: Boolean,
    val supportsTools: Boolean,
    val isChatCompletionsCompatible: Boolean,
    val chatCompletionsEndpoint: String?,
    val recommendedApi: String,
    val description: String
)

/**
 * Pure Kotlin parser for OpenCode Zen/Console (`/zen/v1/models`) and standard
 * OpenAI/OpenRouter/Groq/Gemini `/models` responses (JVM test-safe).
 */
object RemoteModelParser {

    const val OPENCODE_MODELS_URL = "https://opencode.ai/zen/v1/models"

    fun resolveModelsUrl(providerType: AiProviderType, currentEndpoint: String): String {
        if (providerType == AiProviderType.OPENCODE) return OPENCODE_MODELS_URL

        val trimmed = currentEndpoint.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""

        if (trimmed.contains("opencode.ai/", ignoreCase = true)) {
            return OPENCODE_MODELS_URL
        }

        if (trimmed.endsWith("/chat/completions", ignoreCase = true)) {
            return trimmed.removeSuffix("/chat/completions") + "/models"
        }
        if (trimmed.contains(":generateContent", ignoreCase = true)) {
            val base = trimmed.substringBefore("/models/")
            return "$base/models"
        }
        val v1Idx = trimmed.indexOf("/v1")
        return if (v1Idx >= 0) {
            trimmed.substring(0, v1Idx + 3) + "/models"
        } else {
            "$trimmed/models"
        }
    }

    fun normalizeModelId(rawId: String): String {
        val cleaned = rawId.trim()
        return if (cleaned.startsWith("opencode/", ignoreCase = true)) {
            cleaned.substringAfter("/")
        } else {
            cleaned
        }
    }

    fun parseModelsJson(
        rawJson: String,
        providerType: AiProviderType,
        fallbackEndpoint: String
    ): Result<List<RemoteModelOption>> {
        val parsed = try {
            SimpleJsonReader.parse(rawJson.trim())
        } catch (ex: Exception) {
            return Result.failure(IllegalArgumentException("Models JSON parse nahi ho paya: ${ex.message}"))
        }

        val rawList: List<*> = when (parsed) {
            is List<*> -> parsed
            is Map<*, *> -> (parsed["data"] as? List<*>)
                ?: (parsed["models"] as? List<*>)
                ?: return Result.failure(IllegalArgumentException("Models response mein 'data' ya 'models' list nahi mili."))
            else -> return Result.failure(IllegalArgumentException("Invalid models response format."))
        }

        val options = rawList.mapNotNull { entry ->
            val obj = entry as? Map<*, *> ?: return@mapNotNull null
            parseSingleModel(obj, providerType, fallbackEndpoint)
        }.sortedWith(
            compareByDescending<RemoteModelOption> { it.isChatCompletionsCompatible }
                .thenByDescending { it.isFree }
                .thenByDescending { it.supportsTools }
                .thenBy { it.displayName.lowercase(Locale.ROOT) }
        )

        if (options.isEmpty()) {
            return Result.failure(IllegalArgumentException("Endpoint se koi usable model ID nahi mila."))
        }
        return Result.success(options)
    }

    private fun parseSingleModel(
        obj: Map<*, *>,
        providerType: AiProviderType,
        fallbackEndpoint: String
    ): RemoteModelOption? {
        val rawId = (obj["id"] as? String)
            ?: (obj["name"] as? String)?.removePrefix("models/")
            ?: return null
        val id = normalizeModelId(rawId)
        if (id.isBlank()) return null

        val displayName = (obj["name"] as? String)
            ?.removePrefix("models/")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: id

        val description = (obj["description"] as? String)?.trim().orEmpty()

        // Detect free pricing across OpenCode Zen (cost.text.input.price == 0) & OpenRouter (pricing.prompt == "0")
        val costObj = obj["cost"] as? Map<*, *>
        val textCost = costObj?.get("text") as? Map<*, *>
        val inputCost = textCost?.get("input") as? Map<*, *>
        val inputPriceNum = (inputCost?.get("price") as? Number)?.toDouble()

        val pricingObj = obj["pricing"] as? Map<*, *>
        val orPromptNum = (pricingObj?.get("prompt") as? String)?.toDoubleOrNull()
            ?: (pricingObj?.get("prompt") as? Number)?.toDouble()

        val isFree = inputPriceNum == 0.0 ||
            orPromptNum == 0.0 ||
            id.endsWith("-free", ignoreCase = true) ||
            id.endsWith(":free", ignoreCase = true)

        // Capabilities / tool support
        val capabilities = obj["capabilities"] as? Map<*, *>
        val toolsCap = capabilities?.get("tools") as? Map<*, *>
        val supportsTools = (toolsCap?.get("supported") as? Boolean) ?: true

        // OpenCode API compatibility check (chat-completions vs responses/messages/systemone)
        val apiMap = obj["api"] as? Map<*, *>
        val chatCompletionsObj = apiMap?.get("chat-completions") as? Map<*, *>
        val recommendedApi = (obj["recommended_api"] as? String)?.trim().orEmpty()
        val isChatCompatible = when {
            apiMap != null -> chatCompletionsObj != null
            recommendedApi.isNotEmpty() -> recommendedApi.equals("chat-completions", ignoreCase = true)
            else -> true
        }

        val chatBaseUrl = (chatCompletionsObj?.get("base_url") as? String)?.trim()?.trimEnd('/')
        val resolvedChatEndpoint = when {
            !chatBaseUrl.isNullOrEmpty() -> {
                if (chatBaseUrl.endsWith("/chat/completions", ignoreCase = true)) {
                    chatBaseUrl
                } else {
                    "$chatBaseUrl/chat/completions"
                }
            }
            providerType == AiProviderType.OPENCODE && isChatCompatible -> {
                AiProviderType.OPENCODE.defaultEndpoint
            }
            fallbackEndpoint.isNotBlank() -> fallbackEndpoint
            else -> null
        }

        return RemoteModelOption(
            id = id,
            displayName = displayName,
            isFree = isFree,
            supportsTools = supportsTools,
            isChatCompletionsCompatible = isChatCompatible,
            chatCompletionsEndpoint = resolvedChatEndpoint,
            recommendedApi = recommendedApi.ifEmpty { if (isChatCompatible) "chat-completions" else "other" },
            description = description
        )
    }
}

/**
 * HTTP client for fetching live available AI models for OpenCode and OpenAI-compatible providers.
 */
object RemoteModelCatalogClient {

    fun fetchModels(
        providerType: AiProviderType,
        currentEndpoint: String,
        apiKey: String
    ): Result<List<RemoteModelOption>> {
        val url = RemoteModelParser.resolveModelsUrl(providerType, currentEndpoint)
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("Pehle valid API endpoint ya OpenCode preset select karein."))
        }

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "RebyB-Vokey/1.0 (Android)")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.use {
                BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).readText()
            }.orEmpty()
            if (code !in 200..299) {
                val detail = extractErrorMessage(body)
                val suffix = if (detail.isNotBlank()) ": $detail" else ""
                return Result.failure(IllegalStateException("Models fetch failed (HTTP $code$suffix)"))
            }
            RemoteModelParser.parseModelsJson(body, providerType, currentEndpoint)
        } catch (ex: Exception) {
            Result.failure(IllegalStateException("Models fetch error: ${ex.message ?: "network error"}"))
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractErrorMessage(rawBody: String): String {
        val parsed = runCatching { SimpleJsonReader.parse(rawBody.trim()) }.getOrNull() as? Map<*, *>
            ?: return ""
        val err = parsed["error"]
        val msg = when (err) {
            is Map<*, *> -> err["message"]?.toString()
            is String -> err
            else -> null
        } ?: parsed["message"]?.toString()
        return msg?.trim()?.take(120).orEmpty()
    }
}
