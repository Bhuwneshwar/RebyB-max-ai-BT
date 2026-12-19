package com.rebyb.vokey.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.provider.CallLog
import android.provider.MediaStore
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure Kotlin formatting and validation helpers for Phase 2 system/phone tools (JVM test-safe).
 */
object Phase2ToolHelpers {

    fun cleanWifiSsid(rawSsid: String?): String {
        val trimmed = rawSsid?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "<unknown ssid>" || trimmed == "0x") return ""
        return trimmed.removeSurrounding("\"")
    }

    fun smsTypeLabel(typeInt: Int): String = when (typeInt) {
        1 -> "inbox"
        2 -> "sent"
        3 -> "draft"
        4 -> "outbox"
        else -> "other"
    }

    fun callTypeLabel(typeInt: Int): String = when (typeInt) {
        1 -> "incoming"
        2 -> "outgoing"
        3 -> "missed"
        5 -> "rejected"
        6 -> "blocked"
        else -> "other"
    }

    fun sanitizeRecordingLabel(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("\\s+"), "_")
            .replace(Regex("[^a-zA-Z0-9_-]"), "")
            .take(32)
        return cleaned.ifEmpty { "vokey_rec" }
    }

    fun validateShellCommand(command: String): Result<String> {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Shell command khali hai."))
        }
        return Result.success(trimmed)
    }

    fun capShellOutput(raw: String, maxChars: Int = 4000): String {
        val trimmed = raw.trim()
        return if (trimmed.length <= maxChars) trimmed else trimmed.take(maxChars) + "\n...[truncated]"
    }
}

/**
 * Built-in on-device executors for Wi-Fi info, GPS/Network location, SMS read/send,
 * Call Log lookup, Audio recording, and guarded Shell execution — all Screen-OFF safe.
 */
object Phase2PhoneAndSystemTools {

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasFineLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasReadSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasSendSmsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasReadCallLogPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    fun hasRecordAudioPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun getWifiInfo(context: Context): String {
        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val connMgr = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        val wifiEnabled = runCatching { wifiMgr?.isWifiEnabled ?: false }.getOrDefault(false)
        val activeNetwork = connMgr?.activeNetwork
        val caps = activeNetwork?.let { connMgr.getNetworkCapabilities(it) }
        val isWifiConnected = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        val linkProps = activeNetwork?.let { connMgr.getLinkProperties(it) }
        val ipv4 = linkProps?.linkAddresses
            ?.mapNotNull { it.address as? Inet4Address }
            ?.firstOrNull()
            ?.hostAddress
            .orEmpty()

        val transportWifiInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps?.transportInfo as? WifiInfo
        } else {
            null
        }
        val legacyWifiInfo = runCatching { wifiMgr?.connectionInfo }.getOrNull()
        val info = transportWifiInfo ?: legacyWifiInfo

        val rawSsid = info?.ssid
        val cleanSsid = Phase2ToolHelpers.cleanWifiSsid(rawSsid)
        val hasFineLoc = hasFineLocationPermission(context)
        val displaySsid = when {
            cleanSsid.isNotEmpty() -> cleanSsid
            isWifiConnected && !hasFineLoc -> "<Grant Fine Location permission for SSID>"
            isWifiConnected -> "Connected (Hidden/Unknown SSID)"
            else -> ""
        }

        return JSONObject().apply {
            put("ok", true)
            put("wifi_enabled", wifiEnabled)
            put("wifi_connected", isWifiConnected)
            put("ssid", displaySsid)
            put("rssi_dbm", info?.rssi ?: -127)
            put("link_speed_mbps", info?.linkSpeed ?: -1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && info != null) {
                put("wifi_standard", info.wifiStandard)
            }
            put("ip_address", ipv4)
        }.toString()
    }

    /**
     * Fetches current coordinates (for get_location and location-aware weather).
     */
    @SuppressLint("MissingPermission")
    fun resolveCurrentLocation(context: Context): Pair<Location?, String?> {
        if (!hasLocationPermission(context)) {
            return null to "Location permission (ACCESS_FINE_LOCATION / COARSE) granted nahi hai. Settings mein Location permission grant karein."
        }
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null to "LocationManager available nahi hai."

        val provider = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false) ->
                LocationManager.FUSED_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ->
                LocationManager.GPS_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) ->
                LocationManager.NETWORK_PROVIDER
            else -> null
        }

        var location: Location? = null
        if (provider != null) {
            val ref = AtomicReference<Location?>(null)
            val latch = CountDownLatch(1)
            runCatching {
                LocationManagerCompat.getCurrentLocation(
                    lm,
                    provider,
                    null as android.os.CancellationSignal?,
                    ContextCompat.getMainExecutor(context.applicationContext)
                ) { loc: Location? ->
                    ref.set(loc)
                    latch.countDown()
                }
                latch.await(6, TimeUnit.SECONDS)
                location = ref.get()
            }
        }

        if (location == null) {
            val candidates = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            ).mapNotNull { p ->
                runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            }
            location = candidates.maxByOrNull { it.time }
        }

        if (location == null) {
            return null to "Location fix nahi mil paya (GPS/Location ON hai ya nahi check karein)."
        }
        return location to null
    }

    @Suppress("DEPRECATION")
    fun getLocationJson(context: Context): String {
        val (loc, err) = resolveCurrentLocation(context)
        if (loc == null) {
            return JSONObject().put("ok", false).put("error", err ?: "Location unavailable").toString()
        }

        val addressText = runCatching {
            if (Geocoder.isPresent()) {
                val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
                val list = geocoder.getFromLocation(loc.latitude, loc.longitude, 1)
                val addr = list?.firstOrNull()
                listOfNotNull(
                    addr?.subLocality,
                    addr?.locality,
                    addr?.adminArea,
                    addr?.countryName
                ).filter { it.isNotBlank() }.distinct().joinToString(", ")
            } else {
                ""
            }
        }.getOrDefault("")

        val ageSeconds = ((System.currentTimeMillis() - loc.time).coerceAtLeast(0L)) / 1000L
        return JSONObject().apply {
            put("ok", true)
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            put("accuracy_meters", loc.accuracy.toDouble())
            put("provider", loc.provider ?: "unknown")
            put("age_seconds", ageSeconds)
            if (addressText.isNotBlank()) {
                put("address", addressText)
            }
        }.toString()
    }

    fun readSms(context: Context, query: String, limitRaw: Int, boxRaw: String): String {
        if (!hasReadSmsPermission(context)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "READ_SMS permission granted nahi hai. Settings mein grant karein (Android 13-15 par App Info -> Allow restricted settings zaroori ho sakta hai)."
                )
                .toString()
        }

        val limit = limitRaw.coerceIn(1, 20)
        val box = boxRaw.trim().lowercase(Locale.ROOT)
        val uri = when (box) {
            "inbox" -> Telephony.Sms.Inbox.CONTENT_URI
            "sent" -> Telephony.Sms.Sent.CONTENT_URI
            else -> Telephony.Sms.CONTENT_URI
        }
        val cleanQuery = query.trim().lowercase(Locale.ROOT)
        val dateFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        val items = JSONArray()

        return runCatching {
            val projection = arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ
            )
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)

                while (cursor.moveToNext() && items.length() < limit) {
                    val address = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    if (cleanQuery.isNotEmpty() &&
                        !address.lowercase(Locale.ROOT).contains(cleanQuery) &&
                        !body.lowercase(Locale.ROOT).contains(cleanQuery)
                    ) {
                        continue
                    }
                    val dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val typeInt = if (typeIdx >= 0) cursor.getInt(typeIdx) else 1
                    val isRead = if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true

                    items.put(
                        JSONObject()
                            .put("address", address)
                            .put("body", body)
                            .put("type", Phase2ToolHelpers.smsTypeLabel(typeInt))
                            .put("read", isRead)
                            .put("date", if (dateMs > 0L) dateFormat.format(Date(dateMs)) else "")
                    )
                }
            }
            JSONObject()
                .put("ok", true)
                .put("count", items.length())
                .put("messages", items)
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "SMS read failed: ${ex.message ?: "error"}").toString()
        }
    }

    @Suppress("DEPRECATION")
    fun sendSms(context: Context, phoneNumberRaw: String, messageRaw: String): String {
        if (!hasSendSmsPermission(context)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "SEND_SMS permission granted nahi hai. Settings mein grant karein (Android 13-15 par App Info -> Allow restricted settings zaroori ho sakta hai)."
                )
                .toString()
        }

        val number = phoneNumberRaw.trim()
        val message = messageRaw.trim()
        if (number.isEmpty() || message.isEmpty()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "phone_number aur message dono required hain.")
                .toString()
        }

        return runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            } ?: return JSONObject().put("ok", false).put("error", "SmsManager available nahi hai.").toString()

            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(number, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(number, null, message, null, null)
            }
            JSONObject()
                .put("ok", true)
                .put("to", number)
                .put("parts", parts.size)
                .put("message", "$number par SMS bhej diya gaya hai.")
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "SMS send failed: ${ex.message ?: "error"}").toString()
        }
    }

    @SuppressLint("MissingPermission")
    fun getCallLog(context: Context, limitRaw: Int, typeFilterRaw: String): String {
        if (!hasReadCallLogPermission(context)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "READ_CALL_LOG permission granted nahi hai. Settings mein grant karein (Android 13-15 par App Info -> Allow restricted settings zaroori ho sakta hai)."
                )
                .toString()
        }

        val limit = limitRaw.coerceIn(1, 20)
        val filter = typeFilterRaw.trim().lowercase(Locale.ROOT)
        val dateFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        val arr = JSONArray()

        return runCatching {
            val projection = arrayOf(
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.NUMBER,
                CallLog.Calls.TYPE,
                CallLog.Calls.DURATION,
                CallLog.Calls.DATE
            )
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)

                while (cursor.moveToNext() && arr.length() < limit) {
                    val typeInt = if (typeIdx >= 0) cursor.getInt(typeIdx) else 0
                    val typeLabel = Phase2ToolHelpers.callTypeLabel(typeInt)
                    if (filter.isNotEmpty() && filter != "all" && typeLabel != filter) {
                        continue
                    }
                    val cachedName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty() else ""
                    val durationSec = if (durIdx >= 0) cursor.getLong(durIdx) else 0L
                    val dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L

                    arr.put(
                        JSONObject()
                            .put("name", cachedName.ifEmpty { "Unknown" })
                            .put("number", number)
                            .put("type", typeLabel)
                            .put("duration_seconds", durationSec)
                            .put("date", if (dateMs > 0L) dateFormat.format(Date(dateMs)) else "")
                    )
                }
            }

            JSONObject()
                .put("ok", true)
                .put("count", arr.length())
                .put("calls", arr)
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Call log read failed: ${ex.message ?: "error"}").toString()
        }
    }

    @Suppress("DEPRECATION")
    fun recordAudio(context: Context, durationSecondsRaw: Int, labelRaw: String): String {
        if (!hasRecordAudioPermission(context)) {
            return JSONObject().put("ok", false).put("error", "RECORD_AUDIO permission granted nahi hai.").toString()
        }

        val durationSec = durationSecondsRaw.coerceIn(1, 60)
        val cleanLabel = Phase2ToolHelpers.sanitizeRecordingLabel(labelRaw)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${cleanLabel}_$stamp.m4a"

        val outDir = File(context.filesDir, "recordings").apply { mkdirs() }
        val outFile = File(outDir, fileName)

        var recorder: MediaRecorder? = null
        return try {
            recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context.applicationContext)
            } else {
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96_000)
                setAudioSamplingRate(44_100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }

            Thread.sleep(durationSec * 1000L)
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            recorder = null

            val publicUri = copyRecordingToPublicMusic(context, outFile, fileName)
            JSONObject()
                .put("ok", true)
                .put("file_name", fileName)
                .put("internal_path", outFile.absolutePath)
                .put("public_uri", publicUri ?: "")
                .put("duration_seconds", durationSec)
                .put("size_bytes", outFile.length())
                .put("message", "$durationSec second ki audio recording save ho gayi hai ($fileName).")
                .toString()
        } catch (ex: Exception) {
            runCatching { outFile.delete() }
            JSONObject()
                .put("ok", false)
                .put("error", "Audio recording failed: ${ex.message ?: "mic busy"}")
                .toString()
        } finally {
            runCatching { recorder?.release() }
        }
    }

    private fun copyRecordingToPublicMusic(context: Context, sourceFile: File, fileName: String): String? {
        if (!sourceFile.exists() || sourceFile.length() == 0L) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/RebyB-Vokey")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri.toString()
        }.getOrNull()
    }

    fun runShell(commandRaw: String, timeoutSecondsRaw: Int, isEnabled: Boolean): String {
        if (!isEnabled) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Shell tool (run_shell) Settings mein disabled hai. Use enable karne ke liye Settings -> AI Tools mein 'Enable Shell Command Tool' ON karein.")
                .toString()
        }

        val command = Phase2ToolHelpers.validateShellCommand(commandRaw).getOrElse { err ->
            return JSONObject().put("ok", false).put("error", err.message ?: "Invalid command").toString()
        }
        val timeoutSec = timeoutSecondsRaw.coerceIn(1, 20)

        return runCatching {
            val proc = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val outputBuffer = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line = reader.readLine()
                        while (line != null && outputBuffer.length < 6000) {
                            outputBuffer.append(line).append('\n')
                            line = reader.readLine()
                        }
                    }
                }
            }
            readerThread.start()
            val finished = proc.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
            }
            readerThread.join(500L)
            val exitCode = if (finished) proc.exitValue() else -1
            JSONObject()
                .put("ok", finished && exitCode == 0)
                .put("exit_code", exitCode)
                .put("timed_out", !finished)
                .put("output", Phase2ToolHelpers.capShellOutput(outputBuffer.toString()))
                .toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Shell execution failed: ${ex.message ?: "error"}").toString()
        }
    }
}
