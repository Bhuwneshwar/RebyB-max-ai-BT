package com.rebyb.vokey.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.rebyb.vokey.audio.AudioManagerController
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Offline neural TTS playback engine backed by sherpa-onnx (Piper VITS / Kokoro-82M)
 * with sequential streaming queue, immediate interruption, and Bluetooth AudioTrack routing.
 */
class SherpaTtsEngine(
    context: Context,
    private val modelManager: SherpaTtsModelManager,
    private val audioController: AudioManagerController
) {

    private data class QueuedItem(
        val token: Long,
        val text: String,
        val preferredModelId: String,
        val speakerId: Int,
        val speed: Float,
        val useCommunicationRoute: Boolean,
        val isMarkerOnly: Boolean = false,
        val onStart: (() -> Unit)? = null,
        val onDone: (() -> Unit)? = null,
        val onError: ((String) -> Unit)? = null
    )

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "RebyB-SherpaTts").apply { isDaemon = true }
    }

    private val queue = ConcurrentLinkedQueue<QueuedItem>()
    private val isWorkerDraining = AtomicBoolean(false)
    private val generationToken = AtomicLong(0L)
    private val cancelCurrent = AtomicBoolean(false)

    @Volatile
    private var phonemizerInitialized = false
    @Volatile
    private var loadedTts: OfflineTts? = null
    @Volatile
    private var loadedModelId: String? = null
    @Volatile
    private var loadedModelDirPath: String? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    fun hasReadyModel(preferredModelId: String): Boolean {
        return modelManager.findReadyModelDir(preferredModelId) != null
    }

    fun activeModelLabel(preferredModelId: String, speakerId: Int): String? {
        val ready = modelManager.findReadyModelDir(preferredModelId) ?: return null
        val spec = ready.first
        val speakerLabel = spec.speakers.firstOrNull { it.id == speakerId }?.label
            ?: spec.speakers.firstOrNull()?.label
            ?: "Default"
        return "Offline Neural • ${spec.title} ($speakerLabel)"
    }

    fun speak(
        text: String,
        preferredModelId: String,
        speakerId: Int,
        speed: Float,
        useCommunicationRoute: Boolean,
        queueMode: Int,
        onStart: (() -> Unit)? = null,
        onDone: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ): Boolean {
        if (!hasReadyModel(preferredModelId)) {
            return false
        }

        if (queueMode == TextToSpeech.QUEUE_FLUSH) {
            flushQueueAndInterrupt()
        }

        val token = generationToken.get()
        queue.add(
            QueuedItem(
                token = token,
                text = text,
                preferredModelId = preferredModelId,
                speakerId = speakerId,
                speed = speed.coerceIn(0.6f, 1.6f),
                useCommunicationRoute = useCommunicationRoute,
                onStart = onStart,
                onDone = onDone,
                onError = onError
            )
        )
        scheduleDrain()
        return true
    }

    fun enqueueCompletionMarker(onDone: () -> Unit) {
        val token = generationToken.get()
        queue.add(
            QueuedItem(
                token = token,
                text = "",
                preferredModelId = "",
                speakerId = 0,
                speed = 1.0f,
                useCommunicationRoute = false,
                isMarkerOnly = true,
                onDone = onDone
            )
        )
        scheduleDrain()
    }

    fun stop() {
        flushQueueAndInterrupt()
    }

    fun destroy() {
        flushQueueAndInterrupt()
        worker.execute {
            runCatching { loadedTts?.free() }
            loadedTts = null
            loadedModelId = null
            loadedModelDirPath = null
        }
        worker.shutdownNow()
    }

    private fun flushQueueAndInterrupt() {
        generationToken.incrementAndGet()
        cancelCurrent.set(true)
        queue.clear()
        val track = activeTrack
        if (track != null) {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
            }
        }
        mainHandler.post { audioController.abandonSpeechFocus() }
    }

    private fun scheduleDrain() {
        if (!isWorkerDraining.compareAndSet(false, true)) return
        worker.execute {
            try {
                while (true) {
                    val item = queue.poll() ?: break
                    if (item.token != generationToken.get()) continue
                    if (item.isMarkerOnly) {
                        item.onDone?.let { cb -> mainHandler.post { cb.invoke() } }
                        continue
                    }
                    processUtterance(item)
                }
            } finally {
                isWorkerDraining.set(false)
                if (queue.isNotEmpty()) {
                    scheduleDrain()
                } else {
                    mainHandler.post { audioController.abandonSpeechFocus() }
                }
            }
        }
    }

    private fun processUtterance(item: QueuedItem) {
        if (item.token != generationToken.get()) return
        cancelCurrent.set(false)

        try {
            val resolved = modelManager.findReadyModelDir(item.preferredModelId)
                ?: throw IllegalStateException("Sherpa TTS model installed nahi hai.")
            val (spec, modelDir) = resolved
            val tts = ensureEngineLoaded(spec, modelDir)

            if (item.token != generationToken.get() || cancelCurrent.get()) return

            mainHandler.post {
                audioController.requestSpeechFocus(item.useCommunicationRoute)
                item.onStart?.invoke()
            }

            val sampleRate = tts.sampleRate().coerceAtLeast(8000)
            val track = createAudioTrack(sampleRate, item.useCommunicationRoute)
            activeTrack = track

            try {
                val safeSpeakerId = when (spec.architecture) {
                    SherpaModelArchitecture.VITS_PIPER -> 0
                    SherpaModelArchitecture.KOKORO -> {
                        val maxSid = (tts.numSpeakers() - 1).coerceAtLeast(0)
                        item.speakerId.coerceIn(0, maxSid)
                    }
                }

                val hasDevanagari = item.text.any { it in '\u0900'..'\u097F' }
                val shouldPhonemize = spec.architecture == SherpaModelArchitecture.VITS_PIPER ||
                    hasDevanagari ||
                    !File(modelDir, "lexicon-us-en.txt").isFile

                val genConfig = GenerationConfig(
                    silenceScale = 0.22f,
                    speed = item.speed,
                    sid = safeSpeakerId
                )
                val genText: String
                if (shouldPhonemize) {
                    ensurePhonemizerInitialized()
                    val phonemizerLang = when {
                        spec.architecture == SherpaModelArchitecture.VITS_PIPER -> {
                            tts.lang().ifBlank { "hi" }
                        }
                        hasDevanagari -> "hi"
                        else -> "en-us"
                    }
                    genConfig.phonemeCodepoints = phonemizeText(item.text, phonemizerLang)
                    genText = ""
                } else {
                    genText = item.text
                }

                track.play()

                tts.generateWithConfigAndCallback(
                    text = genText,
                    config = genConfig
                ) { floatChunk ->
                    if (item.token != generationToken.get() || cancelCurrent.get()) {
                        0
                    } else {
                        if (floatChunk.isNotEmpty()) {
                            val pcm16 = floatsToPcm16(floatChunk)
                            track.write(pcm16, 0, pcm16.size, AudioTrack.WRITE_BLOCKING)
                        }
                        if (item.token != generationToken.get() || cancelCurrent.get()) 0 else 1
                    }
                }

                if (item.token == generationToken.get() && !cancelCurrent.get()) {
                    runCatching { track.stop() }
                    item.onDone?.let { cb -> mainHandler.post { cb.invoke() } }
                }
            } finally {
                activeTrack = null
                runCatching {
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        track.stop()
                    }
                    track.release()
                }
            }
        } catch (ex: Exception) {
            if (item.token == generationToken.get() && !cancelCurrent.get()) {
                val msg = ex.message ?: "Sherpa offline TTS error"
                item.onError?.let { cb -> mainHandler.post { cb.invoke(msg) } }
            }
        }
    }

    private fun ensureEngineLoaded(spec: SherpaTtsModelSpec, modelDir: File): OfflineTts {
        val current = loadedTts
        if (current != null &&
            loadedModelId == spec.id &&
            loadedModelDirPath == modelDir.absolutePath
        ) {
            return current
        }

        runCatching { loadedTts?.free() }
        loadedTts = null

        val onnxFile = File(modelDir, spec.onnxFileName).takeIf { it.isFile }
            ?: modelDir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".onnx") }
            ?: throw IllegalStateException("ONNX model file nahi mili: ${modelDir.absolutePath}")
        val tokensFile = File(modelDir, "tokens.txt")

        val modelConfig = when (spec.architecture) {
            SherpaModelArchitecture.VITS_PIPER -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = onnxFile.absolutePath,
                    tokens = tokensFile.absolutePath,
                    noiseScale = 0.667f,
                    noiseScaleW = 0.8f,
                    lengthScale = 1.0f
                ),
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )

            SherpaModelArchitecture.KOKORO -> {
                val lexicons = listOf("lexicon-us-en.txt", "lexicon-gb-en.txt", "lexicon-zh.txt")
                    .mapNotNull { name -> File(modelDir, name).takeIf { it.isFile }?.absolutePath }
                    .joinToString(",")
                OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = onnxFile.absolutePath,
                        voices = File(modelDir, "voices.bin").absolutePath,
                        tokens = tokensFile.absolutePath,
                        lexicon = lexicons
                    ),
                    numThreads = 4,
                    debug = false,
                    provider = "cpu"
                )
            }
        }

        val ruleFsts = if (spec.architecture == SherpaModelArchitecture.KOKORO) {
            listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
                .mapNotNull { File(modelDir, it).takeIf { f -> f.isFile }?.absolutePath }
                .joinToString(",")
        } else {
            ""
        }

        val ttsConfig = OfflineTtsConfig(
            model = modelConfig,
            ruleFsts = ruleFsts
        )
        val created = OfflineTts(assetManager = null, config = ttsConfig)
        loadedTts = created
        loadedModelId = spec.id
        loadedModelDirPath = modelDir.absolutePath
        return created
    }

    private fun ensurePhonemizerInitialized() {
        if (phonemizerInitialized) return
        synchronized(this) {
            if (!phonemizerInitialized) {
                piperPhonemizeInitialize(appContext)
                phonemizerInitialized = true
            }
        }
    }

    private fun phonemizeText(text: String, voice: String): Array<IntArray> {
        val result = piperPhonemizeText(text, voice)
            ?: throw IllegalStateException("Phonemization failed for voice=$voice")
        return try {
            Array(result.numSentences) { idx -> result.getPhonemes(idx) }
        } finally {
            result.close()
        }
    }

    private fun createAudioTrack(sampleRate: Int, useCommunicationRoute: Boolean): AudioTrack {
        val attributes: AudioAttributes = audioController.buildTtsAudioAttributes(useCommunicationRoute)
        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBytes * 2, sampleRate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setSessionId(AudioManager.AUDIO_SESSION_ID_GENERATE)
            .build()
    }

    private fun floatsToPcm16(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val clamped = samples[i].coerceIn(-1.0f, 1.0f)
            out[i] = (clamped * Short.MAX_VALUE).roundToInt().toShort()
        }
        return out
    }
}
