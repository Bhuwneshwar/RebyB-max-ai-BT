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
 * Tool call requested by an AI model.
 */
data class AIToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

/**
 * Single message passed to an AI provider, including optional tool-call / tool-result fields.
 */
data class AIMessage(
    val role: String,
    val content: String,
    val toolCalls: List<AIToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null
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
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val temperature: Float = 0.7f,
    val tools: List<AIToolSchema> = emptyList()
) {
    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "You are RebyB Vokey, a friendly personal female AI assistant. " +
                "You speak natural Hindi and Hinglish. Address the user as Boss. " +
                "Your responses should be conversational, helpful, intelligent, and concise."
    }
}

/**
 * Outcome of an AI request, distinguishing final answers, tool calls,
 * and retryable vs non-retryable failures.
 */
sealed class AIResult {
    data class Success(val text: String) : AIResult()
    data class ToolCalls(
        val calls: List<AIToolCall>,
        val partialText: String = ""
    ) : AIResult()
    data class Failure(
        val userMessage: String,
        val retryable: Boolean,
        val statusCode: Int? = null
    ) : AIResult()
}

/**
 * Modular AI provider contract supporting streaming text chunks and tool calls.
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
                setRequestProperty("User-Agent", API_USER_AGENT)
                if (config.apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                }
            }

            val payload = JSONObject().apply {
                put("model", config.model)
                put("stream", true)
                put("temperature", config.temperature.toDouble())
                put("messages", serializeMessages(messages))
                if (config.tools.isNotEmpty()) {
                    put("tools", serializeTools(config.tools))
                    put("tool_choice", "auto")
                }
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
                parseSseStream(connection, onChunk)
            } else {
                parseJsonCompletion(readStreamSafely(connection.inputStream), onChunk)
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

    private suspend fun parseSseStream(
        connection: HttpURLConnection,
        onChunk: (String) -> Unit
    ): AIResult {
        val fullText = StringBuilder()
        val toolAccumulators = linkedMapOf<Int, MutableToolCall>()

        BufferedReader(InputStreamReader(connection.inputStream, StandardCharsets.UTF_8)).use { reader ->
            while (currentCoroutineContext().isActive) {
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break
                if (data.isEmpty()) continue

                val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                val choices = obj.optJSONArray("choices") ?: continue
                if (choices.length() == 0) continue
                val choice = choices.getJSONObject(0)
                val delta = choice.optJSONObject("delta")

                if (delta != null) {
                    if (delta.has("content") && !delta.isNull("content")) {
                        val deltaText = delta.optString("content", "")
                        if (deltaText.isNotEmpty()) {
                            fullText.append(deltaText)
                            onChunk(deltaText)
                        }
                    }

                    val toolCallsArray = delta.optJSONArray("tool_calls")
                    if (toolCallsArray != null) {
                        for (i in 0 until toolCallsArray.length()) {
                            val tc = toolCallsArray.getJSONObject(i)
                            val index = tc.optInt("index", i)
                            val acc = toolAccumulators.getOrPut(index) { MutableToolCall() }
                            val id = tc.optString("id", "")
                            if (id.isNotEmpty()) acc.id = id
                            val fn = tc.optJSONObject("function")
                            if (fn != null) {
                                val fnName = fn.optString("name", "")
                                if (fnName.isNotEmpty()) acc.name += fnName
                                val fnArgs = fn.optString("arguments", "")
                                if (fnArgs.isNotEmpty()) acc.arguments.append(fnArgs)
                            }
                        }
                    }
                } else {
                    val msg = choice.optJSONObject("message")
                    val text = msg?.optString("content", "") ?: ""
                    if (text.isNotEmpty()) {
                        fullText.append(text)
                        onChunk(text)
                    }
                }
            }
        }

        if (toolAccumulators.isNotEmpty()) {
            val calls = toolAccumulators.entries
                .sortedBy { it.key }
                .mapIndexed { idx, entry ->
                    val acc = entry.value
                    AIToolCall(
                        id = acc.id.ifBlank { "call_$idx" },
                        name = acc.name.trim(),
                        argumentsJson = acc.arguments.toString().ifBlank { "{}" }
                    )
                }
                .filter { it.name.isNotEmpty() }

            if (calls.isNotEmpty()) {
                return AIResult.ToolCalls(calls = calls, partialText = fullText.toString().trim())
            }
        }

        val result = fullText.toString().trim()
        return if (result.isEmpty()) {
            AIResult.Failure("AI ne empty response bheja.", retryable = true)
        } else {
            AIResult.Success(result)
        }
    }

    private fun parseJsonCompletion(rawJson: String, onChunk: (String) -> Unit): AIResult {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return AIResult.Failure("AI response parse nahi ho paya.", retryable = false)
        val choices = obj.optJSONArray("choices")
            ?: return AIResult.Failure("AI response mein choices missing hain.", retryable = false)
        if (choices.length() == 0) {
            return AIResult.Failure("AI response empty aaya.", retryable = false)
        }

        val message = choices.getJSONObject(0).optJSONObject("message")
            ?: return AIResult.Failure("AI message missing hai.", retryable = false)

        val toolCallsArray = message.optJSONArray("tool_calls")
        if (toolCallsArray != null && toolCallsArray.length() > 0) {
            val calls = buildList {
                for (i in 0 until toolCallsArray.length()) {
                    val tc = toolCallsArray.getJSONObject(i)
                    val fn = tc.optJSONObject("function") ?: continue
                    val name = fn.optString("name", "").trim()
                    if (name.isNotEmpty()) {
                        add(
                            AIToolCall(
                                id = tc.optString("id", "call_$i"),
                                name = name,
                                argumentsJson = fn.optString("arguments", "{}")
                            )
                        )
                    }
                }
            }
            if (calls.isNotEmpty()) {
                return AIResult.ToolCalls(calls, message.optString("content", "").trim())
            }
        }

        val text = if (message.has("content") && !message.isNull("content")) {
            message.optString("content", "").trim()
        } else {
            ""
        }
        return if (text.isBlank()) {
            AIResult.Failure("AI ne empty response bheja.", retryable = false)
        } else {
            onChunk(text)
            AIResult.Success(text)
        }
    }

    private fun serializeMessages(messages: List<AIMessage>): JSONArray {
        return JSONArray().apply {
            messages.forEach { msg ->
                put(
                    JSONObject().apply {
                        put("role", msg.role)
                        if (msg.toolCalls.isNotEmpty()) {
                            if (msg.content.isNotEmpty()) {
                                put("content", msg.content)
                            } else {
                                put("content", JSONObject.NULL)
                            }
                            put("tool_calls", JSONArray().apply {
                                msg.toolCalls.forEach { call ->
                                    put(JSONObject().apply {
                                        put("id", call.id)
                                        put("type", "function")
                                        put("function", JSONObject().apply {
                                            put("name", call.name)
                                            put("arguments", call.argumentsJson)
                                        })
                                    })
                                }
                            })
                        } else {
                            put("content", msg.content)
                        }
                        if (msg.role == "tool" && !msg.toolCallId.isNullOrBlank()) {
                            put("tool_call_id", msg.toolCallId)
                        }
                    }
                )
            }
        }
    }

    private fun serializeTools(tools: List<AIToolSchema>): JSONArray {
        return JSONArray().apply {
            tools.forEach { tool ->
                put(JSONObject().apply {
                    put("type", "function")
                    put("function", JSONObject().apply {
                        put("name", tool.name)
                        put("description", tool.description)
                        if (tool.parametersJsonString.isNotBlank()) {
                            put("parameters", JSONObject(tool.parametersJsonString))
                        }
                    })
                })
            }
        }
    }

    private class MutableToolCall(
        var id: String = "",
        var name: String = "",
        val arguments: StringBuilder = StringBuilder()
    )

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 35_000
        private const val API_USER_AGENT = "RebyB-Vokey/1.0 (Android)"
    }
}

/**
 * Provider for native Google Gemini REST endpoints (:generateContent / :streamGenerateContent),
 * with functionDeclarations / functionCall support.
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
                setRequestProperty("User-Agent", "RebyB-Vokey/1.0 (Android)")
            }

            val systemText = messages.firstOrNull { it.role == "system" }?.content ?: config.systemPrompt
            val contents = serializeGeminiContents(messages)

            val payload = JSONObject().apply {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
                )
                put("contents", contents)
                put(
                    "generationConfig",
                    JSONObject().put("temperature", config.temperature.toDouble())
                )
                if (config.tools.isNotEmpty()) {
                    put("tools", JSONArray().put(JSONObject().apply {
                        put("functionDeclarations", JSONArray().apply {
                            config.tools.forEach { tool ->
                                put(JSONObject().apply {
                                    put("name", tool.name)
                                    put("description", tool.description)
                                    if (tool.parametersJsonString.isNotBlank()) {
                                        put("parameters", JSONObject(tool.parametersJsonString))
                                    }
                                })
                            }
                        })
                    }))
                }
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
            parseGeminiResponse(body, onChunk)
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

    private fun serializeGeminiContents(messages: List<AIMessage>): JSONArray {
        return JSONArray().apply {
            messages.filter { it.role != "system" }.forEach { msg ->
                when {
                    msg.role == "assistant" && msg.toolCalls.isNotEmpty() -> {
                        val parts = JSONArray()
                        msg.toolCalls.forEach { call ->
                            val argsObj = runCatching { JSONObject(call.argumentsJson) }
                                .getOrDefault(JSONObject())
                            parts.put(
                                JSONObject().put(
                                    "functionCall",
                                    JSONObject().apply {
                                        put("name", call.name)
                                        put("args", argsObj)
                                    }
                                )
                            )
                        }
                        put(JSONObject().put("role", "model").put("parts", parts))
                    }

                    msg.role == "tool" -> {
                        val responseObj = runCatching { JSONObject(msg.content) }
                            .getOrElse { JSONObject().put("result", msg.content) }
                        val part = JSONObject().put(
                            "functionResponse",
                            JSONObject().apply {
                                put("name", msg.toolName ?: "tool")
                                put("response", responseObj)
                            }
                        )
                        put(JSONObject().put("role", "user").put("parts", JSONArray().put(part)))
                    }

                    else -> {
                        put(
                            JSONObject().apply {
                                put("role", if (msg.role == "assistant") "model" else "user")
                                put("parts", JSONArray().put(JSONObject().put("text", msg.content)))
                            }
                        )
                    }
                }
            }
        }
    }

    private fun parseGeminiResponse(rawJson: String, onChunk: (String) -> Unit): AIResult {
        return try {
            val objects = if (rawJson.trimStart().startsWith("[")) {
                val arr = JSONArray(rawJson)
                List(arr.length()) { idx -> arr.getJSONObject(idx) }
            } else {
                listOf(JSONObject(rawJson))
            }

            val textBuilder = StringBuilder()
            val toolCalls = mutableListOf<AIToolCall>()

            objects.forEach { obj ->
                val candidates = obj.optJSONArray("candidates") ?: return@forEach
                if (candidates.length() == 0) return@forEach
                val parts = candidates.getJSONObject(0)
                    .optJSONObject("content")
                    ?.optJSONArray("parts") ?: return@forEach

                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    val fnCall = part.optJSONObject("functionCall")
                    if (fnCall != null) {
                        val name = fnCall.optString("name", "").trim()
                        val args = fnCall.optJSONObject("args")?.toString() ?: "{}"
                        if (name.isNotEmpty()) {
                            toolCalls.add(
                                AIToolCall(
                                    id = "gemini_call_${toolCalls.size}",
                                    name = name,
                                    argumentsJson = args
                                )
                            )
                        }
                    } else if (part.has("text")) {
                        textBuilder.append(part.optString("text", ""))
                    }
                }
            }

            if (toolCalls.isNotEmpty()) {
                return AIResult.ToolCalls(toolCalls, textBuilder.toString().trim())
            }

            val text = textBuilder.toString().trim()
            if (text.isBlank()) {
                AIResult.Failure("Gemini response empty aaya.", retryable = false)
            } else {
                onChunk(text)
                AIResult.Success(text)
            }
        } catch (_: Exception) {
            AIResult.Failure("Gemini response parse nahi ho paya.", retryable = false)
        }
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
