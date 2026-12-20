package com.rebyb.vokey.wakeword

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.rebyb.vokey.ai.SimpleJsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Pure-Kotlin lightweight spectral & temporal acoustic profile of a spoken wake phrase.
 */
data class AcousticVoiceprint(
    val bandEnergies: List<Float>, // 16 normalized spectral energy bins
    val zcr: Float,
    val durationMs: Int,
    val meanRms: Float
)

data class WakeEnrollmentProfile(
    val wakeWord: String,
    val roomNoiseFloorRms: Float,
    val averageVoiceprint: AcousticVoiceprint,
    val sampleCount: Int,
    val enrolledAtMillis: Long
)

data class EnrolledSampleCapture(
    val trimmedPcm: ShortArray,
    val voiceprint: AcousticVoiceprint,
    val peakRms: Float
)

/**
 * Pure-Kotlin DSP & cosine similarity helpers for room-noise calibration, VAD speech trimming,
 * and 16-band spectral voiceprint matching (zero external native dependency, JVM test-safe).
 */
object VoiceprintMath {

    private const val NUM_BANDS = 16
    private const val SAMPLE_RATE_HZ = 16_000
    private const val FRAME_SIZE = 256
    private const val FRAME_STEP = 160

    fun computeRms(samples: ShortArray, offset: Int = 0, length: Int = samples.size): Float {
        if (length <= 0 || offset < 0 || offset + length > samples.size) return 0f
        var sumSq = 0.0
        for (i in offset until (offset + length)) {
            val norm = samples[i] / 32768.0
            sumSq += norm * norm
        }
        return sqrt(sumSq / length).toFloat()
    }

    fun pcm16ToFloats(samples: ShortArray): FloatArray {
        return FloatArray(samples.size) { i -> (samples[i] / 32768.0f).coerceIn(-1f, 1f) }
    }

    fun computePeakFrameRms(samples: ShortArray, frameSize: Int = 320): Float {
        if (samples.isEmpty()) return 0f
        var peak = 0f
        var pos = 0
        val step = frameSize.coerceAtLeast(160)
        while (pos < samples.size) {
            val len = minOf(step, samples.size - pos)
            val rms = computeRms(samples, pos, len)
            if (rms > peak) peak = rms
            pos += step
        }
        return peak
    }

    /**
     * Extracts up to [targetSamples] centered around the highest-energy speech frame so neural
     * speaker embedding models receive adequate vocal context (~0.9-1.0s) even for short wake words.
     */
    fun extractWindowAroundPeak(
        raw: ShortArray,
        targetSamples: Int = SAMPLE_RATE_HZ,
        frameSize: Int = 320
    ): ShortArray {
        if (raw.size <= targetSamples || raw.isEmpty()) return raw
        var peakIndex = 0
        var peakRms = -1f
        var pos = 0
        val step = frameSize.coerceAtLeast(160)
        while (pos < raw.size) {
            val len = minOf(step, raw.size - pos)
            val rms = computeRms(raw, pos, len)
            if (rms > peakRms) {
                peakRms = rms
                peakIndex = pos + len / 2
            }
            pos += step
        }
        val half = targetSamples / 2
        val start = (peakIndex - half).coerceIn(0, raw.size - targetSamples)
        return raw.copyOfRange(start, start + targetSamples)
    }

    /**
     * Trims leading/trailing silence above [noiseFloorRms] and keeps a slight 120ms speech padding.
     */
    fun trimSpeechSegment(
        raw: ShortArray,
        noiseFloorRms: Float = 0.01f,
        sampleRateHz: Int = SAMPLE_RATE_HZ
    ): ShortArray {
        if (raw.isEmpty()) return raw
        val window = (sampleRateHz / 50).coerceAtLeast(160) // 20ms window
        val gate = maxOf(0.016f, noiseFloorRms * 2.1f)

        var firstActive = -1
        var lastActive = -1
        var pos = 0
        while (pos < raw.size) {
            val len = minOf(window, raw.size - pos)
            val rms = computeRms(raw, pos, len)
            if (rms >= gate) {
                if (firstActive < 0) firstActive = pos
                lastActive = pos + len
            }
            pos += window
        }

        if (firstActive < 0 || lastActive <= firstActive) {
            return raw
        }
        val padSamples = (sampleRateHz * 0.12f).toInt()
        val start = (firstActive - padSamples).coerceAtLeast(0)
        val end = (lastActive + padSamples).coerceAtMost(raw.size)
        return raw.copyOfRange(start, end)
    }

    /**
     * Extracts a compact 16-band Goertzel spectral energy fingerprint + zero-crossing rate.
     */
    fun extractVoiceprint(samples: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): AcousticVoiceprint {
        if (samples.size < FRAME_SIZE) {
            return AcousticVoiceprint(
                bandEnergies = List(NUM_BANDS) { 0f },
                zcr = 0f,
                durationMs = ((samples.size * 1000L) / sampleRateHz).toInt(),
                meanRms = computeRms(samples)
            )
        }

        // Logarithmically spaced frequencies from 180 Hz to 6400 Hz covering vocal formants
        val targetFreqs = DoubleArray(NUM_BANDS) { idx ->
            val ratio = idx.toDouble() / (NUM_BANDS - 1)
            180.0 * Math.pow(6400.0 / 180.0, ratio)
        }
        val coeffs = DoubleArray(NUM_BANDS) { idx ->
            2.0 * cos(2.0 * PI * targetFreqs[idx] / sampleRateHz)
        }

        val bandSums = DoubleArray(NUM_BANDS)
        var frameCount = 0
        var zeroCrossings = 0L

        for (i in 1 until samples.size) {
            if ((samples[i] >= 0 && samples[i - 1] < 0) || (samples[i] < 0 && samples[i - 1] >= 0)) {
                zeroCrossings++
            }
        }

        var start = 0
        while (start + FRAME_SIZE <= samples.size) {
            val frameRms = computeRms(samples, start, FRAME_SIZE)
            if (frameRms >= 0.01f) {
                for (b in 0 until NUM_BANDS) {
                    val coeff = coeffs[b]
                    var sPrev = 0.0
                    var sPrev2 = 0.0
                    for (k in 0 until FRAME_SIZE) {
                        val x = samples[start + k] / 32768.0
                        // Hann window weighting reduces spectral leakage cleanly
                        val w = 0.5 * (1.0 - cos(2.0 * PI * k / (FRAME_SIZE - 1)))
                        val s = x * w + coeff * sPrev - sPrev2
                        sPrev2 = sPrev
                        sPrev = s
                    }
                    val power = (sPrev2 * sPrev2 + sPrev * sPrev - coeff * sPrev * sPrev2).coerceAtLeast(1e-12)
                    bandSums[b] += ln(1.0 + power * 100.0)
                }
                frameCount++
            }
            start += FRAME_STEP
        }

        val denom = frameCount.coerceAtLeast(1).toDouble()
        val rawVec = DoubleArray(NUM_BANDS) { b -> bandSums[b] / denom }
        val norm = sqrt(rawVec.sumOf { it * it }).coerceAtLeast(1e-9)
        val normalizedBands = rawVec.map { (it / norm).toFloat() }

        return AcousticVoiceprint(
            bandEnergies = normalizedBands,
            zcr = (zeroCrossings.toDouble() / samples.size.coerceAtLeast(1)).toFloat(),
            durationMs = ((samples.size * 1000L) / sampleRateHz).toInt(),
            meanRms = computeRms(samples)
        )
    }

    fun averageVoiceprints(list: List<AcousticVoiceprint>): AcousticVoiceprint {
        if (list.isEmpty()) {
            return AcousticVoiceprint(List(NUM_BANDS) { 0f }, 0f, 0, 0f)
        }
        val summed = DoubleArray(NUM_BANDS)
        list.forEach { vp ->
            for (i in 0 until minOf(NUM_BANDS, vp.bandEnergies.size)) {
                summed[i] += vp.bandEnergies[i]
            }
        }
        val norm = sqrt(summed.sumOf { it * it }).coerceAtLeast(1e-9)
        val avgBands = summed.map { (it / norm).toFloat() }
        val avgZcr = list.map { it.zcr }.average().toFloat()
        val avgDur = list.map { it.durationMs }.average().toInt()
        val avgRms = list.map { it.meanRms }.average().toFloat()
        return AcousticVoiceprint(avgBands, avgZcr, avgDur, avgRms)
    }

    /**
     * Returns acoustic voice similarity in [0f..1f] combining normalized spectral band cosine similarity
     * and vocal duration consistency.
     */
    fun similarityScore(template: AcousticVoiceprint, candidate: AcousticVoiceprint): Float {
        if (template.bandEnergies.isEmpty() || candidate.bandEnergies.isEmpty()) return 0f
        val size = minOf(template.bandEnergies.size, candidate.bandEnergies.size)
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in 0 until size) {
            val a = template.bandEnergies[i].toDouble()
            val b = candidate.bandEnergies[i].toDouble()
            dot += a * b
            normA += a * a
            normB += b * b
        }
        val cosine = if (normA > 1e-9 && normB > 1e-9) {
            (dot / (sqrt(normA) * sqrt(normB))).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val durationRatio = if (template.durationMs > 0 && candidate.durationMs > 0) {
            val diff = kotlin.math.abs(template.durationMs - candidate.durationMs).toFloat()
            val maxDur = maxOf(template.durationMs, candidate.durationMs).toFloat()
            (1f - (diff / maxDur)).coerceIn(0.3f, 1f)
        } else {
            0.8f
        }
        return (cosine * 0.85f + durationRatio * 0.15f).coerceIn(0f, 1f)
    }
}

/**
 * Pure-Kotlin JSON codec for persisted wake-word enrollment profile (JVM test-safe).
 */
object WakeEnrollmentCodec {

    fun encode(profile: WakeEnrollmentProfile): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"wakeWord\":\"").append(escape(profile.wakeWord)).append("\",")
        sb.append("\"roomNoiseFloorRms\":").append(profile.roomNoiseFloorRms).append(',')
        sb.append("\"sampleCount\":").append(profile.sampleCount).append(',')
        sb.append("\"enrolledAtMillis\":").append(profile.enrolledAtMillis).append(',')
        sb.append("\"zcr\":").append(profile.averageVoiceprint.zcr).append(',')
        sb.append("\"durationMs\":").append(profile.averageVoiceprint.durationMs).append(',')
        sb.append("\"meanRms\":").append(profile.averageVoiceprint.meanRms).append(',')
        sb.append("\"bands\":[")
        profile.averageVoiceprint.bandEnergies.forEachIndexed { idx, v ->
            if (idx > 0) sb.append(',')
            sb.append(v)
        }
        sb.append("]}")
        return sb.toString()
    }

    fun decode(raw: String): WakeEnrollmentProfile? {
        if (raw.isBlank()) return null
        val obj = runCatching { SimpleJsonReader.parse(raw.trim()) }.getOrNull() as? Map<*, *>
            ?: return null
        val wakeWord = obj["wakeWord"]?.toString()?.trim().orEmpty()
        if (wakeWord.isEmpty()) return null
        val bandsRaw = obj["bands"] as? List<*> ?: return null
        val bands = bandsRaw.mapNotNull { (it as? Number)?.toFloat() }
        if (bands.isEmpty()) return null

        return WakeEnrollmentProfile(
            wakeWord = wakeWord,
            roomNoiseFloorRms = (obj["roomNoiseFloorRms"] as? Number)?.toFloat() ?: 0.01f,
            averageVoiceprint = AcousticVoiceprint(
                bandEnergies = bands,
                zcr = (obj["zcr"] as? Number)?.toFloat() ?: 0.05f,
                durationMs = (obj["durationMs"] as? Number)?.toInt() ?: 600,
                meanRms = (obj["meanRms"] as? Number)?.toFloat() ?: 0.05f
            ),
            sampleCount = (obj["sampleCount"] as? Number)?.toInt() ?: 3,
            enrolledAtMillis = (obj["enrolledAtMillis"] as? Number)?.toLong() ?: 0L
        )
    }

    private fun escape(value: String): String {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}

/**
 * Manages "Hey Google" style 3-sample wake-word enrollment, room noise calibration,
 * and persistent PCM recordings used by both Acoustic Voiceprint and Neural Speaker Verification.
 */
class VoiceEnrollmentManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val enrollmentDir = File(appContext.filesDir, "models/enrollment")

    private val _profile = MutableStateFlow(loadProfile())
    val profile: StateFlow<WakeEnrollmentProfile?> = _profile.asStateFlow()

    /**
     * Measures ambient room silence over [durationMs] to calibrate noise gating.
     */
    @SuppressLint("MissingPermission")
    suspend fun measureRoomNoiseFloor(
        durationMs: Int = 900,
        preferredInputDevice: AudioDeviceInfo? = null
    ): Result<Float> = withContext(Dispatchers.IO) {
        val raw = capturePcm(durationMs, preferredInputDevice)
            ?: return@withContext Result.failure(IllegalStateException("Microphone access failed."))
        val rms = VoiceprintMath.computeRms(raw).coerceIn(0.004f, 0.08f)
        Result.success(rms)
    }

    /**
     * Captures a single spoken wake-phrase recording, trims silence, and validates speech energy.
     */
    @SuppressLint("MissingPermission")
    suspend fun captureWakeSample(
        roomNoiseFloorRms: Float,
        durationMs: Int = 2300,
        preferredInputDevice: AudioDeviceInfo? = null,
        onLiveRms: ((Float) -> Unit)? = null
    ): Result<EnrolledSampleCapture> = withContext(Dispatchers.IO) {
        val raw = capturePcm(durationMs, preferredInputDevice, onLiveRms)
            ?: return@withContext Result.failure(IllegalStateException("Microphone record nahi ho paya."))
        val trimmed = VoiceprintMath.trimSpeechSegment(raw, roomNoiseFloorRms)
        val peakRms = VoiceprintMath.computePeakFrameRms(trimmed)
        val durationActualMs = (trimmed.size * 1000) / SAMPLE_RATE_HZ
        if (peakRms < maxOf(0.022f, roomNoiseFloorRms * 1.6f) || durationActualMs < 180) {
            return@withContext Result.failure(
                IllegalStateException("Aawaz bahut dheemi ya chhoti thi. Thoda saaf aur paas se bolein.")
            )
        }
        val voiceprint = VoiceprintMath.extractVoiceprint(trimmed)
        Result.success(EnrolledSampleCapture(trimmed, voiceprint, peakRms))
    }

    fun saveEnrollment(
        wakeWord: String,
        roomNoiseFloorRms: Float,
        samples: List<EnrolledSampleCapture>
    ): WakeEnrollmentProfile {
        val cleanWake = wakeWord.trim().ifEmpty { "Hey Max" }
        val avg = VoiceprintMath.averageVoiceprints(samples.map { it.voiceprint })
        val created = WakeEnrollmentProfile(
            wakeWord = cleanWake,
            roomNoiseFloorRms = roomNoiseFloorRms,
            averageVoiceprint = avg,
            sampleCount = samples.size,
            enrolledAtMillis = System.currentTimeMillis()
        )

        enrollmentDir.mkdirs()
        clearSavedPcmFiles()
        samples.forEachIndexed { idx, sample ->
            writePcm16(File(enrollmentDir, "enroll_$idx.pcm"), sample.trimmedPcm)
        }

        prefs.edit().putString(KEY_ENROLLMENT_JSON, WakeEnrollmentCodec.encode(created)).apply()
        _profile.value = created
        return created
    }

    fun clearEnrollment() {
        clearSavedPcmFiles()
        prefs.edit().remove(KEY_ENROLLMENT_JSON).apply()
        _profile.value = null
    }

    fun loadEnrolledPcmFiles(): List<File> {
        if (!enrollmentDir.isDirectory) return emptyList()
        return enrollmentDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("enroll_") && it.name.endsWith(".pcm") }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    fun readPcm16AsFloats(file: File): FloatArray {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return FloatArray(0)
        val count = bytes.size / 2
        if (count <= 0) return FloatArray(0)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(count) { (buf.short / 32768.0f).coerceIn(-1f, 1f) }
    }

    private fun writePcm16(file: File, samples: ShortArray) {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buf.putShort(it) }
        FileOutputStream(file).use { it.write(buf.array()) }
    }

    private fun clearSavedPcmFiles() {
        enrollmentDir.listFiles()?.forEach { file ->
            if (file.name.startsWith("enroll_")) file.delete()
        }
    }

    private fun loadProfile(): WakeEnrollmentProfile? {
        val raw = prefs.getString(KEY_ENROLLMENT_JSON, null).orEmpty()
        return WakeEnrollmentCodec.decode(raw)
    }

    @SuppressLint("MissingPermission")
    private fun capturePcm(
        durationMs: Int,
        preferredInputDevice: AudioDeviceInfo?,
        onLiveRms: ((Float) -> Unit)? = null
    ): ShortArray? {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return null

        val source = if (preferredInputDevice != null) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
        val totalSamples = ((SAMPLE_RATE_HZ * durationMs) / 1000).coerceAtLeast(SAMPLE_RATE_HZ / 2)
        val output = ShortArray(totalSamples)

        val record = try {
            AudioRecord(
                source,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuffer * 2).coerceAtLeast(3200)
            )
        } catch (_: Exception) {
            return null
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return null
        }

        try {
            if (preferredInputDevice != null) {
                record.setPreferredDevice(preferredInputDevice)
            }
            record.startRecording()
            val chunk = ShortArray(800) // 50ms chunks
            var filled = 0
            while (filled < totalSamples) {
                val toRead = minOf(chunk.size, totalSamples - filled)
                val read = record.read(chunk, 0, toRead)
                if (read <= 0) break
                System.arraycopy(chunk, 0, output, filled, read)
                filled += read
                onLiveRms?.invoke((VoiceprintMath.computeRms(chunk, 0, read) * 5f).coerceIn(0f, 1f))
            }
            onLiveRms?.invoke(0f)
            return if (filled > 0) output.copyOf(filled) else null
        } finally {
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            }
            runCatching { record.release() }
        }
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_wake_enrollment"
        private const val KEY_ENROLLMENT_JSON = "wake_enrollment_profile_json"
        private const val SAMPLE_RATE_HZ = 16_000
    }
}
