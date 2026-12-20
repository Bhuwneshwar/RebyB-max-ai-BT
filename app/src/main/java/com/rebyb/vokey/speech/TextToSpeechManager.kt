package com.rebyb.vokey.speech

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.rebyb.vokey.audio.AudioManagerController
import com.rebyb.vokey.ui.AssistantLanguage
import com.rebyb.vokey.ui.AssistantSettings
import com.rebyb.vokey.ui.VoicePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight descriptor for an installed Android TTS voice.
 */
data class TtsVoiceOption(
    val name: String,
    val localeTag: String,
    val isNetworkOnly: Boolean,
    val label: String
)

/**
 * Pure-Kotlin scoring rules for choosing the sweetest, clearest female Hindi/English TTS voice.
 */
object TtsVoiceRanker {

    private val TOP_SWEET_FEMALE_HINTS = listOf("hia", "hie", "cfn", "hif", "sfm", "ene")
    private val GENERAL_FEMALE_HINTS = listOf("female", "woman", "f00", "f01", "f02", "fem")
    private val MALE_HINTS = listOf("male", "man", "hib", "hic", "hid", "hm", "m00", "m01")

    fun scoreVoice(
        voiceName: String,
        language: String,
        country: String,
        features: Set<String>,
        isNetworkRequired: Boolean,
        quality: Int,
        targetLang: String,
        preferSweetNeural: Boolean,
        isOnline: Boolean
    ): Int {
        var score = 0
        val name = voiceName.lowercase(Locale.ROOT)
        val lang = language.lowercase(Locale.ROOT)
        val ctry = country.uppercase(Locale.ROOT)
        val joinedFeatures = features.joinToString(" ").lowercase(Locale.ROOT)

        val isNotInstalled = features.any { it.equals("notInstalled", ignoreCase = true) } ||
            joinedFeatures.contains("notinstalled")
        if (isNotInstalled) score -= 500

        if (lang == "hi") score += 100
        if (lang == targetLang) score += 20
        if (ctry == "IN") score += 40
        if (quality >= Voice.QUALITY_HIGH) score += 20

        if (preferSweetNeural) {
            if (isOnline && !isNotInstalled) {
                if (isNetworkRequired || name.contains("network") || name.contains("neural") || name.contains("hd")) {
                    score += 45
                }
            } else {
                if (!isNetworkRequired) score += 40 else score -= 80
            }
        } else {
            // Classic FEMALE_HINDI offline-first preference
            if (!isNetworkRequired) score += 35
        }

        if (TOP_SWEET_FEMALE_HINTS.any { name.contains(it) || joinedFeatures.contains(it) }) {
            score += 65
        } else if (GENERAL_FEMALE_HINTS.any { name.contains(it) || joinedFeatures.contains(it) }) {
            score += 45
        }

        if (MALE_HINTS.any { name.contains(it) || joinedFeatures.contains(it) }) {
            score -= 60
        }

        return score
    }
}

/**
 * Manages Android TextToSpeech (including Sweet Neural HD ranking) and optional
 * offline Sherpa-ONNX neural TTS playback, with audio focus & immediate interruption.
 */
class TextToSpeechManager(
    context: Context,
    private val audioController: AudioManagerController,
    private val sherpaEngine: SherpaTtsEngine? = null
) : TextToSpeech.OnInitListener {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = TextToSpeech(appContext, this)
    private var useCommunicationAudioRoute = false
    @Volatile
    private var lastSpeechUsedSherpa = false

    private val utteranceCallbacks = ConcurrentHashMap<String, () -> Unit>()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<TtsVoiceOption>> = _availableVoices.asStateFlow()

    private val _activeVoiceLabel = MutableStateFlow("Initializing TTS...")
    val activeVoiceLabel: StateFlow<String> = _activeVoiceLabel.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            _isReady.value = false
            _activeVoiceLabel.value = "TTS Unavailable"
            _lastError.value = "Text-to-Speech engine initialize nahi ho paya (status=$status)."
            return
        }

        val engine = tts ?: return
        engine.setAudioAttributes(audioController.buildTtsAudioAttributes(useCommunicationAudioRoute))
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _isSpeaking.value = true
                _lastError.value = null
            }

            override fun onDone(utteranceId: String?) {
                val callback = utteranceId?.let { utteranceCallbacks.remove(it) }
                if (utteranceCallbacks.isEmpty()) {
                    _isSpeaking.value = false
                    abandonAudioFocus()
                }
                if (callback != null) {
                    mainHandler.post { callback.invoke() }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleUtteranceError(utteranceId, "TTS playback error aaya.")
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleUtteranceError(utteranceId, "TTS playback error ($errorCode).")
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId != null) {
                    utteranceCallbacks.remove(utteranceId)
                }
                if (utteranceCallbacks.isEmpty()) {
                    _isSpeaking.value = false
                    abandonAudioFocus()
                }
            }
        })

        _isReady.value = true
        _lastError.value = null
        refreshVoices()
    }

    /**
     * Speaks the given text using the user's configured Hindi/English voice, speed, and pitch.
     */
    fun speak(
        text: String,
        settings: AssistantSettings,
        useCommunicationRoute: Boolean = false,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        onDone: (() -> Unit)? = null
    ) {
        val plainText = MarkdownSpeechFormatter.toConversationalSpeechText(
            markdown = text,
            addNaturalPauses = true
        )
        if (plainText.isEmpty()) {
            onDone?.invoke()
            return
        }
        val cleanText = if (HinglishToDevanagariTransliterator.shouldTransliterateForTts(settings)) {
            HinglishToDevanagariTransliterator.transliterate(plainText)
        } else {
            plainText
        }

        if (settings.voicePreference == VoicePreference.OFFLINE_NEURAL && sherpaEngine != null) {
            if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                utteranceCallbacks.clear()
                runCatching { tts?.stop() }
            }
            val started = sherpaEngine.speak(
                text = cleanText,
                preferredModelId = settings.sherpaModelId,
                speakerId = settings.sherpaSpeakerId,
                speed = settings.speechRate,
                useCommunicationRoute = useCommunicationRoute,
                queueMode = queueMode,
                onStart = {
                    _isSpeaking.value = true
                    _lastError.value = null
                    _activeVoiceLabel.value = sherpaEngine.activeModelLabel(
                        settings.sherpaModelId,
                        settings.sherpaSpeakerId
                    ) ?: "Offline Neural TTS"
                },
                onDone = {
                    _isSpeaking.value = false
                    onDone?.invoke()
                },
                onError = { err ->
                    _lastError.value = err
                    _isSpeaking.value = false
                    // Fallback gracefully to Android Sweet Neural TTS if Sherpa failed on utterance
                    speakAndroidTts(
                        cleanText = cleanText,
                        settings = settings.copy(voicePreference = VoicePreference.SWEET_NEURAL),
                        useCommunicationRoute = useCommunicationRoute,
                        queueMode = TextToSpeech.QUEUE_FLUSH,
                        onDone = onDone
                    )
                }
            )
            if (started) {
                lastSpeechUsedSherpa = true
                return
            }
        }

        lastSpeechUsedSherpa = false
        speakAndroidTts(
            cleanText = cleanText,
            settings = settings,
            useCommunicationRoute = useCommunicationRoute,
            queueMode = queueMode,
            onDone = onDone
        )
    }

    private fun speakAndroidTts(
        cleanText: String,
        settings: AssistantSettings,
        useCommunicationRoute: Boolean,
        queueMode: Int,
        onDone: (() -> Unit)?
    ) {
        runOnMain {
            val engine = tts
            if (!_isReady.value || engine == null) {
                _lastError.value = "TTS engine abhi ready nahi hai."
                onDone?.invoke()
                return@runOnMain
            }

            if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                utteranceCallbacks.clear()
                sherpaEngine?.stop()
            }

            if (useCommunicationAudioRoute != useCommunicationRoute) {
                useCommunicationAudioRoute = useCommunicationRoute
                engine.setAudioAttributes(audioController.buildTtsAudioAttributes(useCommunicationRoute))
            }

            applyVoiceAndTuning(engine, settings)
            audioController.requestSpeechFocus(useCommunicationRoute)

            val utteranceId = UUID.randomUUID().toString()
            if (onDone != null) {
                utteranceCallbacks[utteranceId] = onDone
            }

            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val result = engine.speak(cleanText, queueMode, params, utteranceId)
            if (result == TextToSpeech.ERROR) {
                utteranceCallbacks.remove(utteranceId)
                _isSpeaking.value = false
                abandonAudioFocus()
                _lastError.value = "TTS bolne mein fail hua."
                onDone?.invoke()
            } else {
                _isSpeaking.value = true
            }
        }
    }

    /**
     * Enqueues a minimal silent marker after streamed sentences so onDone runs
     * once the entire queued response has finished speaking.
     */
    fun enqueueCompletionMarker(onDone: () -> Unit) {
        if (lastSpeechUsedSherpa && sherpaEngine != null) {
            sherpaEngine.enqueueCompletionMarker {
                _isSpeaking.value = false
                onDone()
            }
            return
        }
        runOnMain {
            val engine = tts
            if (!_isReady.value || engine == null) {
                onDone()
                return@runOnMain
            }
            val markerId = UUID.randomUUID().toString()
            utteranceCallbacks[markerId] = onDone
            val res = engine.playSilentUtterance(15L, TextToSpeech.QUEUE_ADD, markerId)
            if (res == TextToSpeech.ERROR) {
                utteranceCallbacks.remove(markerId)
                onDone()
            }
        }
    }

    /**
     * Immediately interrupts active speech output (e.g., when user starts speaking).
     */
    fun stop() {
        sherpaEngine?.stop()
        lastSpeechUsedSherpa = false
        runOnMain {
            utteranceCallbacks.clear()
            _isSpeaking.value = false
            runCatching { tts?.stop() }
            abandonAudioFocus()
        }
    }

    /**
     * Releases both Android TTS and Sherpa-ONNX engines and audio focus.
     */
    fun destroy() {
        sherpaEngine?.destroy()
        lastSpeechUsedSherpa = false
        runOnMain {
            utteranceCallbacks.clear()
            _isSpeaking.value = false
            _isReady.value = false
            runCatching {
                tts?.stop()
                tts?.shutdown()
            }
            tts = null
            abandonAudioFocus()
        }
    }

    /**
     * Reloads available Hindi/English TTS voices from the system engine.
     */
    fun refreshVoices(settings: AssistantSettings = AssistantSettings()) {
        val engine = tts
        val voices = runCatching { engine?.voices }.getOrNull().orEmpty()
        val relevant = voices
            .filter { voice ->
                val lang = voice.locale.language.lowercase(Locale.ROOT)
                lang == "hi" || lang == "en"
            }
            .sortedWith(
                compareBy<Voice>(
                    { if (it.locale.language.equals("hi", ignoreCase = true)) 0 else 1 },
                    { if (it.isNetworkConnectionRequired) 1 else 0 },
                    { it.name }
                )
            )
            .map { voice ->
                val tag = voice.locale.toLanguageTag()
                val netSuffix = if (voice.isNetworkConnectionRequired) " (Net HD)" else " (Local)"
                TtsVoiceOption(
                    name = voice.name,
                    localeTag = tag,
                    isNetworkOnly = voice.isNetworkConnectionRequired,
                    label = "${voice.locale.displayLanguage} [$tag] • ${voice.name}$netSuffix"
                )
            }
        _availableVoices.value = relevant

        if (settings.voicePreference == VoicePreference.OFFLINE_NEURAL && sherpaEngine != null) {
            val sherpaLabel = sherpaEngine.activeModelLabel(settings.sherpaModelId, settings.sherpaSpeakerId)
            if (sherpaLabel != null) {
                _activeVoiceLabel.value = sherpaLabel
                return
            }
        }

        val best = selectBestVoice(voices, settings)
        _activeVoiceLabel.value = best?.let { "${it.locale.toLanguageTag()} (${it.name})" }
            ?: Locale.forLanguageTag("hi-IN").displayName
    }

    private fun applyVoiceAndTuning(engine: TextToSpeech, settings: AssistantSettings) {
        engine.setSpeechRate(settings.speechRate.coerceIn(0.6f, 1.6f))
        engine.setPitch(settings.speechPitch.coerceIn(0.7f, 1.4f))

        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        val chosen = selectBestVoice(voices, settings)
        if (chosen != null) {
            engine.voice = chosen
            _activeVoiceLabel.value = "${chosen.locale.toLanguageTag()} (${chosen.name})"
        } else {
            val targetLocale = when (settings.language) {
                AssistantLanguage.ENGLISH -> Locale.forLanguageTag("en-IN")
                AssistantLanguage.HINDI,
                AssistantLanguage.HINGLISH -> Locale.forLanguageTag("hi-IN")
            }
            val langResult = engine.setLanguage(targetLocale)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.US
            }
            _activeVoiceLabel.value = engine.voice?.name ?: targetLocale.toLanguageTag()
        }
    }

    private fun selectBestVoice(voices: Set<Voice>, settings: AssistantSettings): Voice? {
        if (voices.isEmpty()) return null

        // Explicit user-selected voice takes top priority
        if (settings.selectedTtsVoiceName.isNotBlank()) {
            voices.firstOrNull { it.name == settings.selectedTtsVoiceName }?.let { return it }
        }

        if (settings.voicePreference == VoicePreference.SYSTEM_DEFAULT) {
            val langPrefix = if (settings.language == AssistantLanguage.ENGLISH) "en" else "hi"
            return voices.firstOrNull {
                it.locale.language.equals(langPrefix, ignoreCase = true) && !it.isNetworkConnectionRequired
            } ?: voices.firstOrNull { it.locale.language.equals(langPrefix, ignoreCase = true) }
        }

        val targetLang = if (settings.language == AssistantLanguage.ENGLISH) "en" else "hi"
        val candidates = voices.filter {
            it.locale.language.equals(targetLang, ignoreCase = true) ||
                it.locale.language.equals("hi", ignoreCase = true)
        }
        if (candidates.isEmpty()) return null

        val online = isNetworkOnline()
        val preferSweetNeural = settings.voicePreference == VoicePreference.SWEET_NEURAL ||
            settings.voicePreference == VoicePreference.OFFLINE_NEURAL
        return candidates.maxByOrNull { voice ->
            TtsVoiceRanker.scoreVoice(
                voiceName = voice.name,
                language = voice.locale.language,
                country = voice.locale.country,
                features = voice.features.orEmpty(),
                isNetworkRequired = voice.isNetworkConnectionRequired,
                quality = voice.quality,
                targetLang = targetLang,
                preferSweetNeural = preferSweetNeural,
                isOnline = online
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun isNetworkOnline(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun handleUtteranceError(utteranceId: String?, message: String) {
        val callback = utteranceId?.let { utteranceCallbacks.remove(it) }
        _lastError.value = message
        if (utteranceCallbacks.isEmpty()) {
            _isSpeaking.value = false
            abandonAudioFocus()
        }
        if (callback != null) {
            mainHandler.post { callback.invoke() }
        }
    }

    private fun abandonAudioFocus() {
        audioController.abandonSpeechFocus()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
