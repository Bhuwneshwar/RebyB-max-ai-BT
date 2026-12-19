package com.rebyb.vokey.ai

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String
)

/**
 * Pure Kotlin HTML / search / weather helpers (JVM test-safe).
 */
object WebContentParser {

    private val SCRIPT_STYLE_REGEX = Regex(
        "<(script|style|noscript|svg)[^>]*>[\\s\\S]*?</\\1>",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val TITLE_REGEX = Regex(
        "<title[^>]*>([\\s\\S]*?)</title>",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val BLOCK_TAG_REGEX = Regex(
        "</?(p|div|li|br|h[1-6]|tr|section|article|header|footer)[^>]*>",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val INLINE_TAG_REGEX = Regex(
        "</?(b|strong|i|em|u|s|span|a|small|code|font)[^>]*>",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val ANY_TAG_REGEX = Regex("<[^>]+>")
    private val DDG_LINK_REGEX = Regex(
        """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val DDG_SNIPPET_REGEX = Regex(
        """class="[^"]*result__snippet[^"]*"[^>]*>([\s\S]*?)</(?:a|div|span)>""",
        setOf(RegexOption.IGNORE_CASE)
    )

    fun extractTitle(html: String): String {
        val raw = TITLE_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
        return decodeHtmlEntities(ANY_TAG_REGEX.replace(raw, "")).replace(Regex("\\s+"), " ").trim()
    }

    fun stripHtmlToText(html: String, maxChars: Int = 5000): String {
        if (html.isBlank()) return ""
        val withoutScripts = SCRIPT_STYLE_REGEX.replace(html, " ")
        val withLineBreaks = BLOCK_TAG_REGEX.replace(withoutScripts, "\n")
        val withoutInlineTags = INLINE_TAG_REGEX.replace(withLineBreaks, "")
        val withoutTags = ANY_TAG_REGEX.replace(withoutInlineTags, " ")
        val decoded = decodeHtmlEntities(withoutTags)
        val cleaned = decoded
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n[ \\t]+"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        val cap = maxChars.coerceIn(500, 12000)
        return if (cleaned.length <= cap) cleaned else cleaned.take(cap) + "\n...[truncated]"
    }

    fun parseDuckDuckGoHtml(html: String, maxResults: Int = 5): List<WebSearchHit> {
        val limit = maxResults.coerceIn(1, 10)
        val links = DDG_LINK_REGEX.findAll(html).toList()
        val snippets = DDG_SNIPPET_REGEX.findAll(html).toList()

        return buildList {
            for (i in links.indices) {
                if (size >= limit) break
                val rawHref = decodeHtmlEntities(links[i].groupValues[1])
                val resolvedUrl = unwrapDuckDuckGoRedirect(rawHref)
                val title = decodeHtmlEntities(ANY_TAG_REGEX.replace(links[i].groupValues[2], ""))
                    .replace(Regex("\\s+"), " ")
                    .trim()
                val rawSnippet = snippets.getOrNull(i)?.groupValues?.getOrNull(1).orEmpty()
                val snippet = decodeHtmlEntities(ANY_TAG_REGEX.replace(rawSnippet, ""))
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (title.isNotEmpty() && resolvedUrl.startsWith("http")) {
                    add(WebSearchHit(title = title, url = resolvedUrl, snippet = snippet))
                }
            }
        }
    }

    fun weatherCodeToDescription(code: Int): String {
        return when (code) {
            0 -> "Clear sky"
            1, 2, 3 -> "Partly cloudy"
            45, 48 -> "Foggy"
            51, 53, 55, 56, 57 -> "Drizzle"
            61, 63, 65, 66, 67 -> "Rain"
            71, 73, 75, 77 -> "Snow"
            80, 81, 82 -> "Rain showers"
            85, 86 -> "Snow showers"
            95, 96, 99 -> "Thunderstorm"
            else -> "Cloudy"
        }
    }

    private fun unwrapDuckDuckGoRedirect(rawUrl: String): String {
        val normalized = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        val uddgIndex = normalized.indexOf("uddg=")
        if (uddgIndex < 0) return normalized
        val encodedPart = normalized.substring(uddgIndex + 5).substringBefore("&")
        return runCatching { URLDecoder.decode(encodedPart, "UTF-8") }.getOrDefault(normalized)
    }

    fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
    }
}

/**
 * Built-in network & hardware utility executors that work in Screen-OFF mode without MacroDroid.
 */
object WebAndUtilityExecutor {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0 Mobile Safari/537.36"

    fun fetchWeather(locationQuery: String): String {
        val query = locationQuery.trim()
        if (query.isEmpty()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "City ya location name zaroori hai (e.g. Delhi, Mumbai).")
                .toString()
        }

        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
            val geoResp = performHttp(geoUrl, "GET", emptyMap(), "")
            if (geoResp.statusCode !in 200..299) {
                return JSONObject().put("ok", false).put("error", "Geocoding HTTP ${geoResp.statusCode}").toString()
            }
            val geoJson = JSONObject(geoResp.body)
            val results = geoJson.optJSONArray("results")
            if (results == null || results.length() == 0) {
                return JSONObject().put("ok", false).put("error", "'$query' location nahi mili.").toString()
            }
            val place = results.getJSONObject(0)
            val lat = place.getDouble("latitude")
            val lon = place.getDouble("longitude")
            val placeName = place.optString("name", query)
            val country = place.optString("country", "")
            val admin1 = place.optString("admin1", "")
            val label = listOf(placeName, admin1, country).filter { it.isNotBlank() }.joinToString(", ")

            fetchWeatherByCoordinates(lat, lon, label)
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Weather fetch error: ${ex.message ?: "network error"}").toString()
        }
    }

    fun fetchWeatherByCoordinates(lat: Double, lon: Double, locationLabel: String): String {
        return runCatching {
            val forecastUrl = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min" +
                "&timezone=auto&forecast_days=1"
            val weatherResp = performHttp(forecastUrl, "GET", emptyMap(), "")
            if (weatherResp.statusCode !in 200..299) {
                return JSONObject().put("ok", false).put("error", "Weather API HTTP ${weatherResp.statusCode}").toString()
            }

            val wJson = JSONObject(weatherResp.body)
            val current = wJson.getJSONObject("current")
            val daily = wJson.optJSONObject("daily")
            val maxTemp = daily?.optJSONArray("temperature_2m_max")?.optDouble(0)
            val minTemp = daily?.optJSONArray("temperature_2m_min")?.optDouble(0)
            val code = current.optInt("weather_code", -1)

            JSONObject().apply {
                put("ok", true)
                put("location", locationLabel.ifBlank { "$lat, $lon" })
                put("temperature_c", current.optDouble("temperature_2m"))
                put("feels_like_c", current.optDouble("apparent_temperature"))
                put("humidity_percent", current.optInt("relative_humidity_2m"))
                put("wind_kmh", current.optDouble("wind_speed_10m"))
                put("condition", WebContentParser.weatherCodeToDescription(code))
                if (maxTemp != null && !maxTemp.isNaN()) put("today_max_c", maxTemp)
                if (minTemp != null && !minTemp.isNaN()) put("today_min_c", minTemp)
            }.toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Weather fetch error: ${ex.message ?: "network error"}").toString()
        }
    }

    fun webSearch(query: String, maxResults: Int = 5): String {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "Search query empty hai.").toString()
        }

        return runCatching {
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val ddgHtmlResp = performHttp(
                url = "https://html.duckduckgo.com/html/?q=$encoded",
                method = "GET",
                headers = mapOf("Accept-Language" to "en-US,en;q=0.9"),
                body = ""
            )
            var hits = if (ddgHtmlResp.statusCode in 200..299) {
                WebContentParser.parseDuckDuckGoHtml(ddgHtmlResp.body, maxResults)
            } else {
                emptyList()
            }

            if (hits.isEmpty()) {
                val iaResp = performHttp(
                    url = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1",
                    method = "GET",
                    headers = emptyMap(),
                    body = ""
                )
                if (iaResp.statusCode in 200..299) {
                    hits = parseInstantAnswerFallback(iaResp.body, maxResults)
                }
            }

            val arr = JSONArray()
            hits.forEach { hit ->
                arr.put(
                    JSONObject()
                        .put("title", hit.title)
                        .put("url", hit.url)
                        .put("snippet", hit.snippet)
                )
            }
            JSONObject()
                .put("ok", true)
                .put("query", cleanQuery)
                .put("count", hits.size)
                .put("results", arr)
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Web search failed: ${ex.message ?: "network error"}").toString()
        }
    }

    private fun parseInstantAnswerFallback(rawJson: String, maxResults: Int): List<WebSearchHit> {
        return runCatching {
            val root = JSONObject(rawJson)
            val list = mutableListOf<WebSearchHit>()
            val abstractText = root.optString("AbstractText", "").trim()
            val abstractUrl = root.optString("AbstractURL", "").trim()
            val heading = root.optString("Heading", "").trim()
            if (abstractText.isNotEmpty() && abstractUrl.isNotEmpty()) {
                list.add(WebSearchHit(title = heading.ifEmpty { abstractUrl }, url = abstractUrl, snippet = abstractText))
            }
            val related = root.optJSONArray("RelatedTopics") ?: JSONArray()
            for (i in 0 until related.length()) {
                if (list.size >= maxResults) break
                val obj = related.optJSONObject(i) ?: continue
                val text = obj.optString("Text", "").trim()
                val url = obj.optString("FirstURL", "").trim()
                if (text.isNotEmpty() && url.isNotEmpty()) {
                    list.add(WebSearchHit(title = text.take(80), url = url, snippet = text))
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    fun scrapeUrl(rawUrl: String, maxChars: Int = 5000): String {
        val url = rawUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return JSONObject().put("ok", false).put("error", "Valid http:// ya https:// URL dein.").toString()
        }

        return runCatching {
            val resp = performHttp(url, "GET", emptyMap(), "")
            if (resp.statusCode !in 200..299) {
                return JSONObject()
                    .put("ok", false)
                    .put("status_code", resp.statusCode)
                    .put("error", "HTTP ${resp.statusCode} while fetching $url")
                    .toString()
            }
            val title = WebContentParser.extractTitle(resp.body)
            val text = WebContentParser.stripHtmlToText(resp.body, maxChars)
            JSONObject()
                .put("ok", true)
                .put("url", url)
                .put("title", title)
                .put("text", text)
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Scrape failed: ${ex.message ?: "network error"}").toString()
        }
    }

    fun executeHttpRequest(
        rawUrl: String,
        methodRaw: String,
        headersJson: String,
        body: String
    ): String {
        val url = rawUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return JSONObject().put("ok", false).put("error", "Valid http:// ya https:// URL dein.").toString()
        }
        val method = methodRaw.trim().uppercase(Locale.ROOT).ifEmpty { "GET" }
        if (method !in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) {
            return JSONObject().put("ok", false).put("error", "Unsupported HTTP method: $method").toString()
        }

        val headers = linkedMapOf<String, String>()
        if (headersJson.isNotBlank()) {
            val parsedHeaders = runCatching { JSONObject(headersJson) }.getOrNull()
                ?: return JSONObject().put("ok", false).put("error", "headers_json valid JSON object hona chahiye.").toString()
            parsedHeaders.keys().forEach { k ->
                headers[k] = parsedHeaders.optString(k, "")
            }
        }

        return runCatching {
            val resp = performHttp(url, method, headers, body)
            val cappedBody = if (resp.body.length > 8000) resp.body.take(8000) + "\n...[truncated]" else resp.body
            JSONObject()
                .put("ok", resp.statusCode in 200..299)
                .put("status_code", resp.statusCode)
                .put("url", url)
                .put("method", method)
                .put("body", cappedBody)
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "HTTP request failed: ${ex.message ?: "network error"}").toString()
        }
    }

    fun setFlashlight(context: Context, enabled: Boolean): String {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return JSONObject().put("ok", false).put("error", "CameraManager available nahi hai.").toString()

        return runCatching {
            val flashCameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facingBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && facingBack
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }

            if (flashCameraId == null) {
                return JSONObject().put("ok", false).put("error", "Is device par camera flashlight nahi mili.").toString()
            }
            cm.setTorchMode(flashCameraId, enabled)
            JSONObject()
                .put("ok", true)
                .put("flashlight_on", enabled)
                .put("message", "Flashlight ${if (enabled) "ON" else "OFF"} kar di gayi hai.")
                .toString()
        }.getOrElse { ex ->
            JSONObject()
                .put("ok", false)
                .put("error", "Flashlight control failed: ${ex.message ?: "camera busy"}")
                .toString()
        }
    }

    fun waitSeconds(rawSeconds: Int): String {
        val clamped = rawSeconds.coerceIn(1, 120)
        return runCatching {
            Thread.sleep(clamped * 1000L)
            JSONObject()
                .put("ok", true)
                .put("waited_seconds", clamped)
                .put("message", "$clamped second wait complete ho gaya.")
                .toString()
        }.getOrElse { ex ->
            JSONObject()
                .put("ok", false)
                .put("error", "Wait interrupted: ${ex.message ?: "interrupted"}")
                .toString()
        }
    }

    private data class HttpResponse(val statusCode: Int, val body: String)

    private fun performHttp(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String
    ): HttpResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body.isNotEmpty() && method in setOf("POST", "PUT", "PATCH", "DELETE")) {
                doOutput = true
                if (!headers.keys.any { it.equals("Content-Type", ignoreCase = true) }) {
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                outputStream.use { os ->
                    os.write(body.toByteArray(StandardCharsets.UTF_8))
                }
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            }.orEmpty()
            HttpResponse(code, text)
        } finally {
            conn.disconnect()
        }
    }
}
