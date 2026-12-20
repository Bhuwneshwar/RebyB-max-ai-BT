package com.rebyb.vokey.wakeword

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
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
import java.io.File
import java.util.Locale

/**
 * Pure-Kotlin SentencePiece/BPE encoder for sherpa-onnx GigaSpeech KWS `tokens.txt`
 * (JVM unit-testable without native libs).
 */
object KwsBpeTokenizer {

    private const val SPIECE_UNDERLINE = "\u2581"

    fun parseTokensVocab(tokensText: String): Map<String, Int> {
        val vocab = linkedMapOf<String, Int>()
        tokensText.lineSequence().forEach { rawLine ->
            val line = rawLine.trimEnd()
            if (line.isBlank()) return@forEach
            val lastSpace = line.lastIndexOf(' ')
            if (lastSpace <= 0) return@forEach
            val token = line.substring(0, lastSpace)
            val id = line.substring(lastSpace + 1).trim().toIntOrNull() ?: return@forEach
            if (!token.startsWith("<")) {
                vocab[token] = id
            }
        }
        return vocab
    }

    /**
     * Tokenizes a single uppercase word prefixed with '▁' into minimum-count, lowest-rank
     * BPE subwords from [vocab].
     */
    fun encodeWord(rawWord: String, vocab: Map<String, Int>): List<String> {
        val clean = rawWord.uppercase(Locale.ROOT).replace(Regex("[^A-Z']"), "")
        if (clean.isEmpty()) return emptyList()

        val target = SPIECE_UNDERLINE + clean
        val n = target.length
        val bestCount = IntArray(n + 1) { Int.MAX_VALUE / 2 }
        val bestRankSum = IntArray(n + 1) { Int.MAX_VALUE / 2 }
        val bestBack = IntArray(n + 1) { -1 }
        val bestToken = arrayOfNulls<String>(n + 1)

        bestCount[0] = 0
        bestRankSum[0] = 0

        for (i in 0 until n) {
            if (bestCount[i] >= Int.MAX_VALUE / 4) continue
            for (j in (i + 1)..n) {
                val sub = target.substring(i, j)
                val id = vocab[sub] ?: continue
                val newCount = bestCount[i] + 1
                val newRank = bestRankSum[i] + id
                if (newCount < bestCount[j] || (newCount == bestCount[j] && newRank < bestRankSum[j])) {
                    bestCount[j] = newCount
                    bestRankSum[j] = newRank
                    bestBack[j] = i
                    bestToken[j] = sub
                }
            }
            // Fallback single char step if unseen character wasn't in vocab
            if (bestCount[i + 1] >= Int.MAX_VALUE / 4) {
                val ch = target.substring(i, i + 1)
                if (ch != SPIECE_UNDERLINE && vocab.containsKey(ch)) {
                    bestCount[i + 1] = bestCount[i] + 1
                    bestRankSum[i + 1] = bestRankSum[i] + (vocab[ch] ?: 500)
                    bestBack[i + 1] = i
                    bestToken[i + 1] = ch
                } else {
                    bestCount[i + 1] = bestCount[i] + 10
                    bestRankSum[i + 1] = bestRankSum[i] + 9999
                    bestBack[i + 1] = i
                    bestToken[i + 1] = null
                }
            }
        }

        val tokens = mutableListOf<String>()
        var cur = n
        while (cur > 0 && bestBack[cur] >= 0) {
            bestToken[cur]?.let { tokens.add(it) }
            cur = bestBack[cur]
        }
        tokens.reverse()
        return tokens
    }

    fun buildEncodedKeywordsFileContent(
        rawWakeWord: String,
        vocab: Map<String, Int>,
        boostingScore: Float,
        triggerThreshold: Float
    ): String {
        return buildEncodedKeywordLines(rawWakeWord, vocab, boostingScore, triggerThreshold)
            .joinToString("\n")
    }

    /**
     * Formats wake phrase variants into sherpa-onnx KeywordSpotter `/` delimited stream keywords string.
     */
    fun buildEncodedKeywordsString(
        rawWakeWord: String,
        vocab: Map<String, Int>,
        boostingScore: Float,
        triggerThreshold: Float
    ): String {
        return buildEncodedKeywordLines(rawWakeWord, vocab, boostingScore, triggerThreshold)
            .joinToString("/")
    }

    private fun buildEncodedKeywordLines(
        rawWakeWord: String,
        vocab: Map<String, Int>,
        boostingScore: Float,
        triggerThreshold: Float
    ): List<String> {
        val cleaned = rawWakeWord
            .trim()
            .replace(Regex("[^A-Za-z' ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "Max" }

        val words = cleaned.split(' ').filter { it.isNotBlank() }
        val phrases = if (words.size == 1) {
            listOf(cleaned, "hey $cleaned", "ok $cleaned")
        } else {
            listOf(cleaned)
        }.distinct()

        val scoreStr = String.format(Locale.US, "%.2f", boostingScore.coerceIn(1.0f, 3.5f))
        val threshStr = String.format(Locale.US, "%.2f", triggerThreshold.coerceIn(0.05f, 0.70f))

        return phrases.mapNotNull { phrase ->
            val subTokens = phrase.split(' ').flatMap { encodeWord(it, vocab) }
            if (subTokens.isEmpty()) null else {
                val label = phrase.uppercase(Locale.ROOT).replace(' ', '_')
                "${subTokens.joinToString(" ")} :$scoreStr #$threshStr @$label"
            }
        }
    }
}

/**
 * Local Neural Keyword Spotter powered by sherpa-onnx Zipformer KWS + optional Boss Voice Match.
 */
class SherpaKwsDetector {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycleMutex = Mutex()

    private var loadedRootPath: String? = null
    private var loadedKeywordsSignature: String? = null
    private var keywordSpotter: KeywordSpotter? = null
    private var cachedVocab: Map<String, Int> = emptyMap()
    private var detectionJob: Job? = null

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lastRejection = MutableStateFlow<String?>(null)
    val lastRejection: StateFlow<String?> = _lastRejection.asStateFlow()

    fun start(
        modelFiles: SherpaKwsModelFiles,
        wakeWord: String,
        boostingScore: Float,
        triggerThreshold: Float,
        roomNoiseFloorRms: Float,
        preferredInputDevice: AudioDeviceInfo? = null,
        candidateVerifier: ((ShortArray) -> VoiceVerificationResult)? = null,
        onInitFailed: (() -> Unit)? = null,
        onWakeWordDetected: () -> Unit
    ) {
        scope.launch {
            lifecycleMutex.withLock {
                stopLocked()
                _lastError.value = null
                _lastRejection.value = null

                val vocab = runCatching {
                    KwsBpeTokenizer.parseTokensVocab(modelFiles.tokensFile.readText())
                }.getOrDefault(emptyMap())

                val keywordsFileContent = KwsBpeTokenizer.buildEncodedKeywordsFileContent(
                    rawWakeWord = wakeWord,
                    vocab = vocab,
                    boostingScore = boostingScore,
                    triggerThreshold = triggerThreshold
                )
                val keywordsStr = KwsBpeTokenizer.buildEncodedKeywordsString(
                    rawWakeWord = wakeWord,
                    vocab = vocab,
                    boostingScore = boostingScore,
                    triggerThreshold = triggerThreshold
                )
                if (keywordsFileContent.isBlank() || keywordsStr.isBlank()) {
                    _lastError.value = "Wake word \"$wakeWord\" tokenize nahi ho paya. English characters use karein."
                    if (onInitFailed != null) mainHandler.post { onInitFailed() }
                    return@withLock
                }

                val activeKeywordsFile = File(modelFiles.rootDir, "active_keywords.txt")
                runCatching { activeKeywordsFile.writeText(keywordsFileContent + "\n") }

                val spotter = try {
                    ensureSpotterLocked(
                        files = modelFiles,
                        activeKeywordsFile = activeKeywordsFile,
                        keywordsFileContent = keywordsFileContent,
                        vocab = vocab,
                        boostingScore = boostingScore,
                        triggerThreshold = triggerThreshold
                    )
                } catch (ex: Throwable) {
                    _lastError.value = "Neural KWS model load failed: ${ex.message ?: "unknown"}"
                    if (onInitFailed != null) mainHandler.post { onInitFailed() }
                    return@withLock
                }

                detectionJob = scope.launch {
                    runCaptureLoop(
                        spotter = spotter,
                        roomNoiseFloorRms = roomNoiseFloorRms,
                        preferredInputDevice = preferredInputDevice,
                        candidateVerifier = candidateVerifier,
                        onWakeWordDetected = onWakeWordDetected
                    )
                }
            }
        }
    }

    fun stop() {
        runBlocking {
            lifecycleMutex.withLock {
                stopLocked()
            }
        }
    }

    fun release() {
        runBlocking {
            lifecycleMutex.withLock {
                stopLocked()
                runCatching { keywordSpotter?.release() }
                keywordSpotter = null
                loadedRootPath = null
                cachedVocab = emptyMap()
            }
        }
    }

    private suspend fun stopLocked() {
        detectionJob?.cancelAndJoin()
        detectionJob = null
        _isListening.value = false
        _rmsLevel.value = 0f
    }

    private fun ensureSpotterLocked(
        files: SherpaKwsModelFiles,
        activeKeywordsFile: File,
        keywordsFileContent: String,
        vocab: Map<String, Int>,
        boostingScore: Float,
        triggerThreshold: Float
    ): KeywordSpotter {
        val current = keywordSpotter
        if (current != null &&
            loadedRootPath == files.rootDir.absolutePath &&
            loadedKeywordsSignature == keywordsFileContent
        ) {
            return current
        }
        runCatching { keywordSpotter?.release() }

        val keywordsPath = activeKeywordsFile.takeIf { it.isFile }?.absolutePath
            ?: File(files.rootDir, "keywords.txt").takeIf { it.isFile }?.absolutePath
            ?: activeKeywordsFile.absolutePath

        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = files.encoderFile.absolutePath,
                    decoder = files.decoderFile.absolutePath,
                    joiner = files.joinerFile.absolutePath
                ),
                tokens = files.tokensFile.absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            ),
            maxActivePaths = 4,
            keywordsFile = keywordsPath,
            keywordsScore = boostingScore.coerceIn(1.0f, 3.5f),
            keywordsThreshold = triggerThreshold.coerceIn(0.05f, 0.70f),
            numTrailingBlanks = 2
        )
        val created = KeywordSpotter(assetManager = null, config = config)
        keywordSpotter = created
        loadedRootPath = files.rootDir.absolutePath
        loadedKeywordsSignature = keywordsFileContent
        cachedVocab = vocab
        return created
    }

    @SuppressLint("MissingPermission")
    private fun CoroutineScope.runCaptureLoop(
        spotter: KeywordSpotter,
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
            _lastError.value = "AudioRecord buffer unsupported."
            return
        }

        var audioRecord: AudioRecord? = null
        var stream: OnlineStream? = null
        var detected = false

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
                (minBuffer * 2).coerceAtLeast(FRAME_SAMPLES * 4)
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                _lastError.value = "Microphone AudioRecord initialize nahi ho paya."
                return
            }
            if (preferredInputDevice != null) {
                audioRecord.setPreferredDevice(preferredInputDevice)
            }

            stream = spotter.createStream("")
            if (stream.ptr == 0L) {
                _lastError.value = "Neural KWS keyword stream invalid hai."
                return
            }

            audioRecord.startRecording()
            _isListening.value = true

            val chunk = ShortArray(FRAME_SAMPLES)
            val ringBuffer = ShortArray(RING_BUFFER_SAMPLES)
            var ringPos = 0
            var ringFilled = 0
            val energyFloor = maxOf(0.015f, roomNoiseFloorRms * 1.6f)

            while (isActive) {
                val read = audioRecord.read(chunk, 0, chunk.size)
                if (read <= 0) continue

                for (i in 0 until read) {
                    ringBuffer[ringPos] = chunk[i]
                    ringPos = (ringPos + 1) % RING_BUFFER_SAMPLES
                    if (ringFilled < RING_BUFFER_SAMPLES) ringFilled++
                }

                val rms = VoiceprintMath.computeRms(chunk, 0, read)
                _rmsLevel.value = (rms * 5f).coerceIn(0f, 1f)

                val floatSamples = FloatArray(read) { i -> (chunk[i] / 32768.0f).coerceIn(-1f, 1f) }
                stream.acceptWaveform(floatSamples, SAMPLE_RATE_HZ)

                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val keyword = spotter.getResult(stream).keyword
                    if (keyword.isNotBlank()) {
                        spotter.reset(stream)

                        val recentPcm = extractLinearRing(ringBuffer, ringPos, ringFilled)
                        val trimmed = VoiceprintMath.trimSpeechSegment(recentPcm, roomNoiseFloorRms)
                        val peakRms = VoiceprintMath.computePeakFrameRms(trimmed)
                        if (peakRms < energyFloor) {
                            _lastRejection.value =
                                "Ignored weak sound ($keyword, peak ${String.format(Locale.US, "%.3f", peakRms)} < ${String.format(Locale.US, "%.3f", energyFloor)})"
                            continue
                        }

                        if (candidateVerifier != null) {
                            val speakerAudio = if (trimmed.size >= 11_200) {
                                trimmed
                            } else {
                                VoiceprintMath.extractWindowAroundPeak(recentPcm, targetSamples = 14_400)
                            }
                            val verdict = candidateVerifier(speakerAudio)
                            if (!verdict.accepted) {
                                _lastRejection.value =
                                    "${verdict.reason ?: "${verdict.method} mismatch"} [KWS: $keyword]"
                                continue
                            }
                            _lastRejection.value =
                                "Matched $keyword (${verdict.method} ${String.format(Locale.US, "%.2f", verdict.score)})"
                        } else {
                            _lastRejection.value =
                                "Matched $keyword (peak ${String.format(Locale.US, "%.3f", peakRms)})"
                        }

                        detected = true
                        break
                    }
                }
                if (detected) break
            }
        } catch (ex: SecurityException) {
            _lastError.value = "Wake-word listener ko microphone permission chahiye."
        } catch (ex: Throwable) {
            _lastError.value = "Neural KWS error: ${ex.message ?: "unknown"}"
        } finally {
            _isListening.value = false
            _rmsLevel.value = 0f
            runCatching {
                if (audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            runCatching { audioRecord?.release() }
            runCatching { stream?.release() }
        }

        if (detected && isActive) {
            mainHandler.post { onWakeWordDetected() }
        }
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
        private const val FRAME_SAMPLES = 1_600
        private const val RING_BUFFER_SAMPLES = SAMPLE_RATE_HZ * 2 // 2s rolling audio
    }
}
