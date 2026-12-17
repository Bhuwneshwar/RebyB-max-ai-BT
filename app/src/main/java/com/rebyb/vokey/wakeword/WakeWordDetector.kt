package com.rebyb.vokey.wakeword

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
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
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

/**
 * Local offline wake-word detector using AudioRecord + Vosk grammar spotting.
 * Runs completely on-device without streaming microphone audio to any server.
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

    /**
     * Starts continuous local wake-word listening using the provided Vosk model directory.
     */
    fun start(
        modelDir: File,
        wakeWord: String,
        sensitivity: Float,
        preferredInputDevice: AudioDeviceInfo? = null,
        onWakeWordDetected: () -> Unit
    ) {
        scope.launch {
            lifecycleMutex.withLock {
                stopLocked()
                _lastError.value = null

                val model = try {
                    loadModelLocked(modelDir)
                } catch (ex: Exception) {
                    _lastError.value = "Wake-word model load fail hua: ${ex.message ?: "unknown"}"
                    return@withLock
                }

                val phrases = buildWakePhrases(wakeWord)
                val grammarJson = buildGrammarJson(phrases)
                val clampedSensitivity = sensitivity.coerceIn(0.2f, 1.0f)

                detectionJob = scope.launch {
                    runCaptureLoop(
                        model = model,
                        phrases = phrases,
                        grammarJson = grammarJson,
                        sensitivity = clampedSensitivity,
                        preferredInputDevice = preferredInputDevice,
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
        preferredInputDevice: AudioDeviceInfo?,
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

            recognizer = Recognizer(model, SAMPLE_RATE_HZ.toFloat(), grammarJson)
            audioRecord.startRecording()
            _isListening.value = true

            val buffer = ShortArray(FRAME_SAMPLES)
            // Higher sensitivity lowers the minimum RMS energy gate
            val rmsThreshold = 0.015f + (1f - sensitivity) * 0.045f
            val allowPartialMatch = sensitivity >= 0.55f
            var speechEnergyFrames = 0

            while (isActive) {
                val read = audioRecord.read(buffer, 0, buffer.size)
                if (read <= 0) continue

                val rms = computeNormalizedRms(buffer, read)
                _rmsLevel.value = (rms * 5f).coerceIn(0f, 1f)
                if (rms >= rmsThreshold) {
                    speechEnergyFrames = (speechEnergyFrames + 1).coerceAtMost(20)
                } else if (speechEnergyFrames > 0) {
                    speechEnergyFrames--
                }

                val isFinal = recognizer.acceptWaveForm(buffer, read)
                if (isFinal) {
                    val text = extractField(recognizer.result, "text")
                    if (matchesWakePhrase(text, phrases) && speechEnergyFrames > 0) {
                        wakeDetected = true
                        break
                    }
                } else if (allowPartialMatch && speechEnergyFrames >= 2) {
                    val partial = extractField(recognizer.partialResult, "partial")
                    if (matchesWakePhrase(partial, phrases)) {
                        wakeDetected = true
                        break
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

    private fun computeNormalizedRms(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val norm = samples[i] / 32768.0
            sumSq += norm * norm
        }
        return sqrt(sumSq / count).toFloat()
    }

    private fun buildWakePhrases(rawWakeWord: String): List<String> {
        val cleaned = rawWakeWord
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "max" }

        return listOf(
            cleaned,
            "hey $cleaned",
            "ok $cleaned",
            "hello $cleaned"
        ).distinct()
    }

    private fun buildGrammarJson(phrases: List<String>): String {
        val arr = JSONArray()
        phrases.forEach { arr.put(it) }
        arr.put("[unk]")
        return arr.toString()
    }

    private fun extractField(jsonText: String?, field: String): String {
        if (jsonText.isNullOrBlank()) return ""
        return try {
            JSONObject(jsonText).optString(field, "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun matchesWakePhrase(transcript: String, phrases: List<String>): Boolean {
        if (transcript.isBlank()) return false
        val normalized = transcript.lowercase(Locale.ROOT).trim()
        if (normalized == "[unk]") return false
        return phrases.any { phrase ->
            normalized == phrase || normalized.contains(" $phrase") || normalized.startsWith("$phrase ")
        }
    }

    companion object {
        private const val SAMPLE_RATE_HZ = 16_000
        private const val FRAME_SAMPLES = 1_600 // 100 ms chunks
    }
}
