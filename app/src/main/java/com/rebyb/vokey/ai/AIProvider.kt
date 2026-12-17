package com.rebyb.vokey.ai

import com.rebyb.vokey.ui.AiProviderType
import com.rebyb.vokey.ui.AssistantLanguage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Single message passed to an AI provider.
 */
data class AIMessage(
    val role: String,
    val content: String
)

/**
 * Runtime configuration for an AI completion request.
 */
data class AIRequestConfig(
    val providerType: AiProviderType,
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val language: AssistantLanguage,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT
) {
    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "You are RebyB Vokey, a friendly personal female AI assistant. " +
                "You speak natural Hindi and Hinglish. Address the user as Boss. " +
                "Your responses should be conversational, helpful, intelligent, and concise."
    }
}

/**
 * Outcome of an AI request, distinguishing retryable transient failures from
 * configuration/authentication errors.
 */
sealed class AIResult {
    data class Success(val text: String) : AIResult()
    data class Failure(
        val userMessage: String,
        val retryable: Boolean,
        val statusCode: Int? = null
    ) : AIResult()
}

/**
 * Modular AI provider contract supporting streaming text chunks.
 */
interface AIProvider {
    suspend fun streamChat(
        config: AIRequestConfig,
        messages: List<AIMessage>,
        onChunk: (String) -> Unit
    ): AIResult
}

/**
 * Provider for OpenAI Chat Completions and compatible endpoints
 * (OpenAI, Gemini OpenAI-compat, Groq, OpenRouter, or custom servers).
 */
class OpenAICompatibleProvider : AIProvider {

    override suspend fun streamChat(
        config: AIRequestConfig,
        messages: List<AIMessage>,
        onChunk: (String) -> Unit
    ): AIResult {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(config.endpoint)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "text/event-stream, application/json")
                if (config.apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                }
            }

            val payload = JSONObject().apply {
                put("model", config.model)
                put("stream", true)
                put("temperature", 0.7)
                put("messages", JSONArray().apply {
                    messages.forEach { msg ->
                        put(
                            JSONObject().apply {
                                put("role", msg.role)
                                put("content", msg.content)
                            }
                        )
                    }
                })
            }

            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                val errBody = readStreamSafely(connection.errorStream)
                return mapHttpFailure(code, errBody)
            }

            val contentType = connection.contentType.orEmpty().lowercase()
            if (contentType.contains("text/event-stream")) {
                val fullText = StringBuilder()
                BufferedReader(InputStreamReader(connection.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        if (data.isEmpty()) continue

                        val deltaText = extractOpenAiDelta(data)
                        if (deltaText.isNotEmpty()) {
                            fullText.append(deltaText)
                            onChunk(deltaText)
                        }
                    }
                }
                val result = fullText.toString().trim()
                if (result.isEmpty()) {
                    AIResult.Failure("AI ne empty response bheja.", retryable = true)
                } else {
                    AIResult.Success(result)
                }
            } else {
                val rawJson = readStreamSafely(connection.inputStream)
                val text = extractOpenAiMessage(rawJson)
                if (text.isBlank()) {
                    AIResult.Failure("AI response parse nahi ho paya.", retryable = false)
                } else {
                    onChunk(text)
                    AIResult.Success(text)
                }
            }
        } catch (ex: IOException) {
            AIResult.Failure(
                userMessage = "Network timeout ya connection error: ${ex.message ?: "check internet"}",
                retryable = true
            )
        } catch (ex: Exception) {
            AIResult.Failure(
                userMessage = "AI request error: ${ex.message ?: "unknown error"}",
                retryable = false
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractOpenAiDelta(jsonLine: String): String {
        return try {
            val obj = JSONObject(jsonLine)
            val choices = obj.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val choice = choices.getJSONObject(0)
            val delta = choice.optJSONObject("delta")
            if (delta != null && delta.has("content") && !delta.isNull("content")) {
                delta.optString("content", "")
            } else {
                val msg = choice.optJSONObject("message")
                msg?.optString("content", "") ?: ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractOpenAiMessage(rawJson: String): String {
        return try {
            val obj = JSONObject(rawJson)
            val choices = obj.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content", "")
                ?.trim()
                .orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 35_000
    }
}

/**
 * Provider for native Google Gemini REST endpoints (:generateContent / :streamGenerateContent).
 */
class GeminiNativeProvider : AIProvider {

    override suspend fun streamChat(
        config: AIRequestConfig,
        messages: List<AIMessage>,
        onChunk: (String) -> Unit
    ): AIResult {
        var connection: HttpURLConnection? = null
        return try {
            val endpointWithKey = if (config.endpoint.contains("key=")) {
                config.endpoint
            } else {
                val separator = if (config.endpoint.contains("?")) "&" else "?"
                "${config.endpoint}${separator}key=${config.apiKey}"
            }

            val url = URL(endpointWithKey)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 35_000
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val systemText = messages.firstOrNull { it.role == "system" }?.content ?: config.systemPrompt
            val contents = JSONArray().apply {
                messages.filter { it.role != "system" }.forEach { msg ->
                    put(
                        JSONObject().apply {
                            put("role", if (msg.role == "assistant") "model" else "user")
                            put("parts", JSONArray().put(JSONObject().put("text", msg.content)))
                        }
                    )
                }
            }

            val payload = JSONObject().apply {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
                )
                put("contents", contents)
            }

            OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                return mapHttpFailure(code, readStreamSafely(connection.errorStream))
            }

            val body = readStreamSafely(connection.inputStream)
            val text = extractGeminiText(body)
            if (text.isBlank()) {
                AIResult.Failure("Gemini response empty aaya.", retryable = false)
            } else {
                onChunk(text)
                AIResult.Success(text)
            }
        } catch (ex: IOException) {
            AIResult.Failure(
                userMessage = "Network timeout ya connection error: ${ex.message ?: "check internet"}",
                retryable = true
            )
        } catch (ex: Exception) {
            AIResult.Failure(
                userMessage = "Gemini request error: ${ex.message ?: "unknown error"}",
                retryable = false
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractGeminiText(rawJson: String): String {
        return try {
            val root = if (rawJson.trimStart().startsWith("[")) {
                val arr = JSONArray(rawJson)
                val sb = StringBuilder()
                for (i in 0 until arr.length()) {
                    sb.append(extractCandidateText(arr.getJSONObject(i)))
                }
                return sb.toString().trim()
            } else {
                JSONObject(rawJson)
            }
            extractCandidateText(root).trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractCandidateText(obj: JSONObject): String {
        val candidates = obj.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val parts = candidates.getJSONObject(0)
            .optJSONObject("content")
            ?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            sb.append(parts.getJSONObject(i).optString("text", ""))
        }
        return sb.toString()
    }
}

private fun readStreamSafely(stream: java.io.InputStream?): String {
    if (stream == null) return ""
    return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
}

private fun mapHttpFailure(code: Int, errorBody: String): AIResult.Failure {
    val apiMessage = runCatching {
        JSONObject(errorBody).optJSONObject("error")?.optString("message")
    }.getOrNull()?.takeIf { it.isNotBlank() }

    val (msg, retryable) = when (code) {
        401, 403 -> "API key invalid ya unauthorized hai (HTTP $code)." to false
        404 -> "API endpoint ya model name galat hai (HTTP 404)." to false
        429 -> "Rate limit hit hui hai (HTTP 429). Thodi der baad try karein." to true
        in 500..599 -> "AI server temporarily unavailable hai (HTTP $code)." to true
        else -> "AI API error (HTTP $code)${apiMessage?.let { ": $it" } ?: ""}" to false
    }
    return AIResult.Failure(userMessage = msg, retryable = retryable, statusCode = code)
}
