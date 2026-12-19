package com.rebyb.vokey.ai

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.rebyb.vokey.ui.AssistantSettings
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class EmailResultPayload(
    val source: String,
    val from: String,
    val subject: String,
    val date: String,
    val preview: String,
    val appPackage: String = ""
)

/**
 * Pure Kotlin helpers for Email Notification matching and IMAP response parsing (JVM test-safe).
 */
object EmailHelpers {

    private val KNOWN_EMAIL_PACKAGES = setOf(
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.yahoo.mobile.client.android.mail",
        "com.fsck.k9",
        "net.thunderbird.android",
        "com.samsung.android.email.provider",
        "com.xiaomi.email",
        "com.miui.email",
        "org.kman.AquaMail",
        "com.readdle.spark",
        "ch.protonmail.android",
        "me.proton.android.mail",
        "ru.mail.mailapp"
    )

    private val EXISTS_REGEX = Regex("""\*\s+(\d+)\s+EXISTS""", RegexOption.IGNORE_CASE)
    private val MIME_BOUNDARY_LINE = Regex("""(?m)^--[A-Za-z0-9'()+_,-./:=? ]{6,}$""")
    private val MIME_HEADER_LINE = Regex("""(?im)^Content-(Type|Transfer-Encoding|Disposition):.*$""")

    fun isEmailNotification(packageName: String, category: String?): Boolean {
        if (category == Notification.CATEGORY_EMAIL) return true
        return packageName.trim() in KNOWN_EMAIL_PACKAGES
    }

    fun escapeImapString(raw: String): String {
        val cleaned = raw.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$cleaned\""
    }

    fun parseImapExistsCount(lines: List<String>): Int {
        for (line in lines) {
            val match = EXISTS_REGEX.find(line)
            if (match != null) {
                return match.groupValues[1].toIntOrNull() ?: 0
            }
        }
        return 0
    }

    fun parseImapFetchMessage(rawBlock: String): EmailResultPayload {
        val normalized = rawBlock.replace("\r\n", "\n").replace("\r", "\n")
        val headerFields = extractHeaderFields(normalized)
        val from = headerFields["from"].orEmpty().ifBlank { "Unknown sender" }
        val subject = headerFields["subject"].orEmpty().ifBlank { "(No subject)" }
        val date = headerFields["date"].orEmpty()

        // Extract text body after HEADER.FIELDS block or BODY[TEXT] marker
        val textMarkerIdx = normalized.indexOf("BODY[TEXT]", ignoreCase = true)
        val rawBody = if (textMarkerIdx >= 0) {
            val braceEnd = normalized.indexOf('\n', startIndex = textMarkerIdx)
            if (braceEnd >= 0) normalized.substring(braceEnd + 1) else ""
        } else {
            normalized.substringAfter("\n\n", "")
        }

        val cleanedBody = cleanBodyPreview(rawBody)
        return EmailResultPayload(
            source = "imap",
            from = from,
            subject = subject,
            date = date,
            preview = cleanedBody
        )
    }

    private fun extractHeaderFields(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var currentKey: String? = null
        val currentVal = StringBuilder()

        fun flush() {
            val key = currentKey ?: return
            result[key] = decodeMimeWords(currentVal.toString().trim())
            currentKey = null
            currentVal.clear()
        }

        text.lineSequence().forEach { line ->
            if ((line.startsWith(" ") || line.startsWith("\t")) && currentKey != null) {
                currentVal.append(' ').append(line.trim())
            } else {
                val colon = line.indexOf(':')
                if (colon in 1..20) {
                    val key = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                    if (key in setOf("from", "subject", "date")) {
                        flush()
                        currentKey = key
                        currentVal.append(line.substring(colon + 1).trim())
                    } else if (currentKey != null) {
                        flush()
                    }
                } else if (line.isBlank() && currentKey != null) {
                    flush()
                }
            }
        }
        flush()
        return result
    }

    fun cleanBodyPreview(rawBody: String, maxChars: Int = 500): String {
        var text = rawBody
        // Stop before trailing IMAP tagged completion line e.g. "A3 OK ..."
        val okIdx = text.indexOf("\nA3 OK", ignoreCase = true)
        if (okIdx >= 0) text = text.substring(0, okIdx)
        val parenEnd = text.lastIndexOf("\n)")
        if (parenEnd > 0 && parenEnd > text.length - 40) {
            text = text.substring(0, parenEnd)
        }
        text = MIME_BOUNDARY_LINE.replace(text, " ")
        text = MIME_HEADER_LINE.replace(text, " ")
        text = text.replace("=3D", "=").replace("=\n", "")
        text = WebContentParser.stripHtmlToText(text, maxChars * 2)
        val singleLine = text.replace(Regex("\\s+"), " ").trim()
        return if (singleLine.length <= maxChars) singleLine else singleLine.take(maxChars) + "..."
    }

    private fun decodeMimeWords(input: String): String {
        val regex = Regex("""=\?([^?]+)\?([BQ])\?([^?]+)\?=""", RegexOption.IGNORE_CASE)
        return regex.replace(input) { match ->
            val encoding = match.groupValues[2].uppercase(Locale.ROOT)
            val payload = match.groupValues[3]
            runCatching {
                if (encoding == "B") {
                    String(Base64.getDecoder().decode(payload), StandardCharsets.UTF_8)
                } else {
                    payload.replace("_", " ")
                }
            }.getOrDefault(match.value)
        }
    }
}

/**
 * Persists the latest email captured from [VokeyEmailNotificationListenerService].
 */
object EmailNotificationStore {
    private const val PREFS_NAME = "rebyb_vokey_email_cache"
    private const val KEY_LATEST_JSON = "latest_email_json"

    fun isNotificationAccessEnabled(context: Context): Boolean {
        return NotificationManagerCompat.getEnabledListenerPackages(context.applicationContext)
            .contains(context.packageName)
    }

    fun saveLatestEmailNotification(
        context: Context,
        from: String,
        subjectOrPreview: String,
        packageName: String,
        timestampMs: Long
    ) {
        val dateStr = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(timestampMs))
        val obj = JSONObject().apply {
            put("from", from.trim())
            put("subject", subjectOrPreview.trim().lineSequence().firstOrNull().orEmpty())
            put("preview", subjectOrPreview.trim())
            put("date", dateStr)
            put("package", packageName)
            put("timestamp_ms", timestampMs)
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LATEST_JSON, obj.toString())
            .apply()
    }

    fun readLatestEmailNotification(context: Context): EmailResultPayload? {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LATEST_JSON, null)
            ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            EmailResultPayload(
                source = "notification",
                from = obj.optString("from", "Unknown"),
                subject = obj.optString("subject", ""),
                date = obj.optString("date", ""),
                preview = obj.optString("preview", ""),
                appPackage = obj.optString("package", "")
            )
        }.getOrNull()
    }
}

/**
 * Minimal TLS IMAP client for reading the latest INBOX message without external mail JARs.
 */
object ImapEmailClient {

    fun fetchLatestInboxEmail(
        host: String,
        port: Int,
        email: String,
        appPassword: String
    ): Result<EmailResultPayload> {
        val cleanHost = host.trim()
        val cleanEmail = email.trim()
        val cleanPass = appPassword.trim()
        if (cleanHost.isEmpty() || cleanEmail.isEmpty() || cleanPass.isEmpty()) {
            return Result.failure(IllegalArgumentException("IMAP host, email, aur app password required hain."))
        }

        return runCatching {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val socket = (factory.createSocket() as SSLSocket).apply {
                connect(InetSocketAddress(cleanHost, port.coerceIn(1, 65535)), 12_000)
                soTimeout = 15_000
                startHandshake()
            }

            socket.use { ssl ->
                val reader = BufferedReader(InputStreamReader(ssl.inputStream, StandardCharsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(ssl.outputStream, StandardCharsets.UTF_8))

                // Greeting
                val greeting = reader.readLine()
                    ?: throw IllegalStateException("IMAP server ne response nahi diya.")
                if (!greeting.contains("OK", ignoreCase = true)) {
                    throw IllegalStateException("IMAP greeting error: $greeting")
                }

                // A1 LOGIN
                val loginLines = sendCommand(
                    writer,
                    reader,
                    "A1",
                    "LOGIN ${EmailHelpers.escapeImapString(cleanEmail)} ${EmailHelpers.escapeImapString(cleanPass)}"
                )
                if (!hasTaggedOk(loginLines, "A1")) {
                    val reason = loginLines.lastOrNull().orEmpty()
                    throw IllegalStateException("IMAP login failed (App Password check karein): $reason")
                }

                // A2 SELECT INBOX
                val selectLines = sendCommand(writer, reader, "A2", "SELECT INBOX")
                if (!hasTaggedOk(selectLines, "A2")) {
                    throw IllegalStateException("INBOX select failed.")
                }
                val existsCount = EmailHelpers.parseImapExistsCount(selectLines)
                if (existsCount <= 0) {
                    runCatching { sendCommand(writer, reader, "A4", "LOGOUT") }
                    throw IllegalStateException("Inbox khali hai (0 emails).")
                }

                // A3 FETCH latest message using BODY.PEEK so unread state stays untouched
                val fetchLines = sendCommand(
                    writer,
                    reader,
                    "A3",
                    "FETCH $existsCount (BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE)] BODY.PEEK[TEXT]<0.1400>)"
                )
                runCatching { sendCommand(writer, reader, "A4", "LOGOUT") }

                if (!hasTaggedOk(fetchLines, "A3")) {
                    throw IllegalStateException("Latest email fetch failed.")
                }
                EmailHelpers.parseImapFetchMessage(fetchLines.joinToString("\n"))
            }
        }
    }

    private fun sendCommand(
        writer: BufferedWriter,
        reader: BufferedReader,
        tag: String,
        command: String
    ): List<String> {
        writer.write("$tag $command\r\n")
        writer.flush()

        val lines = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: break
            lines.add(line)
            if (line.startsWith("$tag ", ignoreCase = true)) {
                break
            }
        }
        return lines
    }

    private fun hasTaggedOk(lines: List<String>, tag: String): Boolean {
        return lines.any { it.startsWith("$tag OK", ignoreCase = true) }
    }
}

/**
 * Unified executor supporting both IMAP and Notification Listener sources for get_latest_email.
 */
object EmailReaderExecutor {

    fun getLatestEmail(
        context: Context,
        settings: AssistantSettings,
        sourceRaw: String = "auto"
    ): String {
        val source = sourceRaw.trim().lowercase(Locale.ROOT).ifEmpty { "auto" }
        val imapConfigured = settings.imapEmail.isNotBlank() && settings.imapAppPassword.isNotBlank()

        if (source == "notification") {
            return readFromNotification(context, imapError = null)
        }

        if (source == "imap") {
            if (!imapConfigured) {
                return JSONObject()
                    .put("ok", false)
                    .put("error", "IMAP email/app password Settings mein configured nahi hai.")
                    .toString()
            }
            val imapResult = ImapEmailClient.fetchLatestInboxEmail(
                host = settings.imapHost,
                port = settings.imapPort,
                email = settings.imapEmail,
                appPassword = settings.imapAppPassword
            )
            return imapResult.fold(
                onSuccess = { payloadToJson(it) },
                onFailure = { err ->
                    JSONObject().put("ok", false).put("error", err.message ?: "IMAP error").toString()
                }
            )
        }

        // Auto mode: prefer IMAP if configured, fallback to Notification cache
        var imapError: String? = null
        if (imapConfigured) {
            val imapResult = ImapEmailClient.fetchLatestInboxEmail(
                host = settings.imapHost,
                port = settings.imapPort,
                email = settings.imapEmail,
                appPassword = settings.imapAppPassword
            )
            imapResult.onSuccess { return payloadToJson(it) }
            imapError = imapResult.exceptionOrNull()?.message
        }

        return readFromNotification(context, imapError)
    }

    private fun readFromNotification(context: Context, imapError: String?): String {
        val cached = EmailNotificationStore.readLatestEmailNotification(context)
        if (cached != null) {
            return payloadToJson(cached, fallbackNote = imapError)
        }

        val listenerEnabled = EmailNotificationStore.isNotificationAccessEnabled(context)
        val errorMsg = buildString {
            if (!imapError.isNullOrBlank()) {
                append("IMAP failed ($imapError). ")
            }
            if (!listenerEnabled) {
                append("Notification Access aur IMAP dono ready nahi hain. Settings -> Email Reader mein IMAP App Password dalein ya Notification Access enable karein.")
            } else {
                append("Notification Access ON hai, lekin abhi tak koi naya email notification capture nahi hua hai (ya Settings mein IMAP App Password add karein).")
            }
        }
        return JSONObject().put("ok", false).put("error", errorMsg).toString()
    }

    private fun payloadToJson(payload: EmailResultPayload, fallbackNote: String? = null): String {
        return JSONObject().apply {
            put("ok", true)
            put("source", payload.source)
            put("from", payload.from)
            put("subject", payload.subject)
            put("date", payload.date)
            put("preview", payload.preview)
            if (payload.appPackage.isNotBlank()) put("app_package", payload.appPackage)
            if (!fallbackNote.isNullOrBlank()) put("imap_fallback_note", fallbackNote)
        }.toString()
    }
}
