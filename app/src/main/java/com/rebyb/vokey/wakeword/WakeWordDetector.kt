package com.rebyb.vokey.wakeword

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.rebyb.vokey.ai.SimpleJsonReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.Locale

data class VoskDetectionEvaluation(
    val matched: Boolean,
    val transcript: String,
    val minTokenConfidence: Float,
    val rejectionReason: String? = null
)

/**
 * Pure-Kotlin wake-phrase matcher, decoy grammar builder, and Vosk confidence gate
 * (JVM unit-testable without org.json or native Vosk libs).
 */
object WakePhraseMatcher {

    val NEGATIVE_DECOY_WORDS = listOf(
        "thanks", "thank", "next", "back", "backs", "asks", "ask", "tax",
        "box", "six", "fix", "mix", "makes", "takes", "fact", "facts", "relax",
        "yes", "no", "yeah", "nope", "okay", "ok", "hello", "hey", "hi",
        "haan", "nahi", "kya", "theek", "accha", "bolo", "suno", "sun",
        "start", "stop", "wait", "time", "check", "call", "please", "sorry"
    )

    fun buildWakePhrases(rawWakeWord: String): List<String> {
        val cleaned = rawWakeWord
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "max" }

        val words = cleaned.split(' ').filter { it.isNotBlank() }
        return if (words.size == 1) {
            listOf(
                cleaned,
                "hey $cleaned",
                "ok $cleaned",
                "hello $cleaned"
            ).distinct()
        } else {
            // Keep multi-word wake phrases strict so a stray single word does not misfire
            listOf(cleaned)
        }
    }

    fun buildGrammarJson(phrases: List<String>): String {
        val wakeTokens = phrases.flatMap { it.split(' ') }.map { it.trim() }.toSet()
        val decoys = NEGATIVE_DECOY_WORDS.filter { decoy ->
            decoy !in phrases && decoy !in wakeTokens
        }
        val allItems = phrases + decoys + "[unk]"
        val sb = StringBuilder()
        sb.append('[')
        allItems.forEachIndexed { idx, item ->
            if (idx > 0) sb.append(',')
            sb.append('"').append(item.replace("\"", "\\\"")).append('"')
        }
        sb.append(']')
        return sb.toString()
    }

    fun requiredConfidence(sensitivity: Float, singleWordWake: Boolean): Float {
        val clamped = sensitivity.coerceIn(0.2f, 1.0f)
        // Higher sensitivity lowers confidence bar gently; single-word triggers require extra certainty
        val base = 0.85f - ((clamped - 0.2f) * 0.24f)
        val adjusted = if (singleWordWake) base + 0.06f else base
        return adjusted.coerceIn(0.56f, 0.92f)
    }

    fun matchesPhraseBoundary(transcript: String, phrases: List<String>): String? {
        if (transcript.isBlank()) return null
        val normalized = transcript
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized == "[unk]" || normalized.isEmpty()) return null

        val paddedTranscript = " $normalized "
        return phrases.firstOrNull { phrase ->
            paddedTranscript.contains(" $phrase ")
        }
    }

    fun evaluateWordResult(
        rawJson: String?,
        phrases: List<String>,
        minWordConf: Float,
        isFinal: Boolean
    ): VoskDetectionEvaluation {
        if (rawJson.isNullOrBlank()) {
            return VoskDetectionEvaluation(false, "", 0f, "empty")
        }
        val obj = runCatching { SimpleJsonReader.parse(rawJson.trim()) }.getOrNull() as? Map<*, *>
            ?: return VoskDetectionEvaluation(false, "", 0f, "invalid json")

        val textKey = if (isFinal) "text" else "partial"
        val transcript = obj[textKey]?.toString()?.trim().orEmpty()
        val matchedPhrase = matchesPhraseBoundary(transcript, phrases)
            ?: return VoskDetectionEvaluation(false, transcript, 0f, "phrase mismatch")

        val resultKey = if (isFinal) "result" else "partial_result"
        val tokenEntries = obj[resultKey] as? List<*>
        if (tokenEntries == null || tokenEntries.isEmpty()) {
            // If confidence array is unavailable in an older partial result, do not accept partials blindly
            return if (isFinal) {
                VoskDetectionEvaluation(true, transcript, 1.0f, null)
            } else {
                VoskDetectionEvaluation(false, transcript, 0f, "missing partial confidence")
            }
        }

        val wakeWords = matchedPhrase.split(' ').filter { it.isNotBlank() }.toSet()
        val confidences = tokenEntries.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            val word = map["word"]?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val conf = (map["conf"] as? Number)?.toFloat() ?: return@mapNotNull null
            if (word in wakeWords) conf else null
        }

        val minConf = confidences.minOrNull() ?: 0f
        if (confidences.isEmpty() || minConf < minWordConf) {
            return VoskDetectionEvaluation(
                matched = false,
                transcript = transcript,
                minTokenConfidence = minConf,
                rejectionReason = "Low Vosk confidence (${String.format(Locale.US, "%.2f", minConf)} < ${String.format(Locale.US, "%.2f", minWordConf)})"
            )
        }

        return VoskDetectionEvaluation(
            matched = true,
            transcript = transcript,
            minTokenConfidence = minConf,
            rejectionReason = null
        )
    }
}

/**
 * Local offline wake-word detector using AudioRecord + Enhanced Vosk (word confidence,
 * confusable decoy grammar, multi-frame stability, and optional Boss Voice Match).
 */
class WakeWordDetector {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycleMutex = Mutex()

    private var loadedModelPath: String? = null
    private var voskModel: Model? = null
    private var detectionJob: Job? = null

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lastRejection = MutableStateFlow<String?>(null)
    val lastRejection: StateFlow<String?> = _lastRejection.asStateFlow()

    /**
     * Starts continuous local wake-word listening using the provided Vosk model directory.
     */
    fun start(
        modelDir: File,
        wakeWord: String,
        sensitivity: Float,
        roomNoiseFloorRms: Float = 0.01f,
        preferredInputDevice: AudioDeviceInfo? = null,
        candidateVerifier: ((ShortArray) -> VoiceVerificationResult)? = null,
        onWakeWordDetected: () -> Unit
    ) {
        scope.launch {
            lifecycleMutex.withLock {
                stopLocked()
                _lastError.value = null
                _lastRejection.value = null

                val model = try {
                    loadModelLocked(modelDir)
                } catch (ex: Exception) {
                    _lastError.value = "Wake-word model load fail hua: ${ex.message ?: "unknown"}"
                    return@withLock
                }

                val phrases = WakePhraseMatcher.buildWakePhrases(wakeWord)
                val grammarJson = WakePhraseMatcher.buildGrammarJson(phrases)
                val clampedSensitivity = sensitivity.coerceIn(0.2f, 1.0f)

                detectionJob = scope.launch {
                    runCaptureLoop(
                        model = model,
                        phrases = phrases,
                        grammarJson = grammarJson,
                        sensitivity = clampedSensitivity,
                        roomNoiseFloorRms = roomNoiseFloorRms,
                        preferredInputDevice = preferredInputDevice,
                        candidateVerifier = candidateVerifier,
                        onWakeWordDetected = onWakeWordDetected
                    )
                }
            }
        }
    }

    /**
     * Stops wake-word capture and waits for AudioRecord to release so SpeechRecognizer
     * can acquire the microphone cleanly without conflicts.
     */
    fun stop() {
        runBlocking {
            lifecycleMutex.withLock {
                stopLocked()
            }
        }
    }

    /**
     * Stops listening and frees native Vosk model memory.
     */
    fun release() {
        runBlocking {
            lifecycleMutex.withLock {
                stopLocked()
                runCatching { voskModel?.close() }
                voskModel = null
                loadedModelPath = null
            }
        }
    }

    private suspend fun stopLocked() {
        detectionJob?.cancelAndJoin()
        detectionJob = null
        _isListening.value = false
        _rmsLevel.value = 0f
    }

    private fun loadModelLocked(modelDir: File): Model {
        val current = voskModel
        if (current != null && loadedModelPath == modelDir.absolutePath) {
            return current
        }
        runCatching { voskModel?.close() }
        val loaded = Model(modelDir.absolutePath)
        voskModel = loaded
        loadedModelPath = modelDir.absolutePath
        return loaded
    }

    @SuppressLint("MissingPermission")
    private fun CoroutineScope.runCaptureLoop(
        model: Model,
        phrases: List<String>,
        grammarJson: String,
        sensitivity: Float,
        roomNoiseFloorRms: Float,
        preferredInputDevice: AudioDeviceInfo?,
        candidateVerifier: ((ShortArray) -> VoiceVerificationResult)?,
        onWakeWordDetected: () -> Unit
    ) {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            _lastError.value = "AudioRecord buffer size unsupported hai."
            _isListening.value = false
            return
        }

        val bufferSizeBytes = (minBuffer * 2).coerceAtLeast(FRAME_SAMPLES * 4)
        var audioRecord: AudioRecord? = null
        var recognizer: Recognizer? = null
        var wakeDetected = false

        try {
            val source = if (preferredInputDevice != null) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }
            audioRecord = AudioRecord(
                source,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSizeBytes
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                _lastError.value = "Microphone AudioRecord initialize nahi ho paya."
                _isListening.value = false
                return
            }

            if (preferredInputDevice != null) {
                audioRecord.setPreferredDevice(preferredInputDevice)
            }

            recognizer = Recognizer(model, SAMPLE_RATE_HZ.toFloat(), grammarJson).apply {
                setWords(true)
                setPartialWords(true)
            }
            audioRecord.startRecording()
            _isListening.value = true

            val buffer = ShortArray(FRAME_SAMPLES)
            val ringBuffer = ShortArray(RING_BUFFER_SAMPLES)
            var ringPos = 0
            var ringFilled = 0

            val rmsThreshold = maxOf(
                0.016f + (1f - sensitivity) * 0.040f,
                roomNoiseFloorRms * 1.9f
            )
            val isSingleWordWake = phrases.firstOrNull()?.contains(' ') != true
            val minWordConf = WakePhraseMatcher.requiredConfidence(sensitivity, isSingleWordWake)
            val allowStablePartial = sensitivity >= 0.60f

            var speechEnergyFrames = 0
            var stablePartialPhrase: String? = null
            var stablePartialStreak = 0

            while (isActive) {
                val read = audioRecord.read(buffer, 0, buffer.size)
                if (read <= 0) continue

                for (i in 0 until read) {
                    ringBuffer[ringPos] = buffer[i]
                    ringPos = (ringPos + 1) % RING_BUFFER_SAMPLES
                    if (ringFilled < RING_BUFFER_SAMPLES) ringFilled++
                }

                val rms = VoiceprintMath.computeRms(buffer, 0, read)
                _rmsLevel.value = (rms * 5f).coerceIn(0f, 1f)
                if (rms >= rmsThreshold) {
                    speechEnergyFrames = (speechEnergyFrames + 1).coerceAtMost(25)
                } else if (speechEnergyFrames > 0) {
                    speechEnergyFrames--
                }

                val isFinal = recognizer.acceptWaveForm(buffer, read)
                if (isFinal) {
                    stablePartialPhrase = null
                    stablePartialStreak = 0

                    val eval = WakePhraseMatcher.evaluateWordResult(
                        rawJson = recognizer.result,
                        phrases = phrases,
                        minWordConf = minWordConf,
                        isFinal = true
                    )
                    if (eval.matched && speechEnergyFrames > 0) {
                        if (verifyCandidateAudio(ringBuffer, ringPos, ringFilled, roomNoiseFloorRms, rmsThreshold, candidateVerifier)) {
                            wakeDetected = true
                            break
                        }
                    } else if (eval.rejectionReason != null && eval.transcript.isNotBlank() && eval.transcript != "[unk]") {
                        _lastRejection.value = eval.rejectionReason
                    }
                } else if (allowStablePartial && speechEnergyFrames >= 3) {
                    val eval = WakePhraseMatcher.evaluateWordResult(
                        rawJson = recognizer.partialResult,
                        phrases = phrases,
                        minWordConf = (minWordConf + 0.05f).coerceAtMost(0.93f),
                        isFinal = false
                    )
                    if (eval.matched) {
                        if (stablePartialPhrase == eval.transcript) {
                            stablePartialStreak++
                        } else {
                            stablePartialPhrase = eval.transcript
                            stablePartialStreak = 1
                        }
                        if (stablePartialStreak >= REQUIRED_PARTIAL_STREAK) {
                            stablePartialPhrase = null
                            stablePartialStreak = 0
                            if (verifyCandidateAudio(ringBuffer, ringPos, ringFilled, roomNoiseFloorRms, rmsThreshold, candidateVerifier)) {
                                wakeDetected = true
                                break
                            }
                            runCatching { recognizer.reset() }
                        }
                    } else {
                        stablePartialPhrase = null
                        stablePartialStreak = 0
                    }
                }
            }
        } catch (ex: SecurityException) {
            _lastError.value = "Wake-word listener ko microphone permission chahiye."
        } catch (ex: Exception) {
            _lastError.value = "Wake-word detector error: ${ex.message ?: "unknown"}"
        } finally {
            _isListening.value = false
            _rmsLevel.value = 0f
            runCatching {
                if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            runCatching { audioRecord?.release() }
            runCatching { recognizer?.close() }
        }

        // Notify on Main after AudioRecord is completely released so SpeechRecognizer has clean mic access
        if (wakeDetected && isActive) {
            mainHandler.post { onWakeWordDetected() }
        }
    }

    private fun verifyCandidateAudio(
        ringBuffer: ShortArray,
        ringPos: Int,
        ringFilled: Int,
        roomNoiseFloorRms: Float,
        rmsThreshold: Float,
        candidateVerifier: ((ShortArray) -> VoiceVerificationResult)?
    ): Boolean {
        val rawTail = extractLinearRing(ringBuffer, ringPos, ringFilled)
        val trimmed = VoiceprintMath.trimSpeechSegment(rawTail, roomNoiseFloorRms)
        val speechRms = VoiceprintMath.computePeakFrameRms(trimmed)
        if (speechRms < rmsThreshold * 0.7f) {
            _lastRejection.value =
                "Room noise gate blocked misfire (peak ${String.format(Locale.US, "%.3f", speechRms)})"
            return false
        }
        if (candidateVerifier == null) {
            _lastRejection.value = "Matched Vosk wake word (peak ${String.format(Locale.US, "%.3f", speechRms)})"
            return true
        }
        val speakerAudio = if (trimmed.size >= 11_200) {
            trimmed
        } else {
            VoiceprintMath.extractWindowAroundPeak(rawTail, targetSamples = 14_400)
        }
        val verdict = candidateVerifier(speakerAudio)
        if (!verdict.accepted) {
            _lastRejection.value = verdict.reason ?: "${verdict.method} mismatch"
            return false
        }
        _lastRejection.value = "Matched wake (${verdict.method} ${String.format(Locale.US, "%.2f", verdict.score)})"
        return true
    }

    private fun extractLinearRing(ring: ShortArray, writePos: Int, filled: Int): ShortArray {
        val out = ShortArray(filled)
        val start = if (filled < ring.size) 0 else writePos
        for (i in 0 until filled) {
            out[i] = ring[(start + i) % ring.size]
        }
        return out
    }

    companion object {
        private const val SAMPLE_RATE_HZ = 16_000
        private const val FRAME_SAMPLES = 1_600 // 100 ms chunks
        private const val RING_BUFFER_SAMPLES = SAMPLE_RATE_HZ * 2 // 2s rolling capture
        private const val REQUIRED_PARTIAL_STREAK = 5 // ~500ms stable partial match
    }
}
