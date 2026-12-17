package com.rebyb.vokey.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.rebyb.vokey.ui.AssistantLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages Android SpeechRecognizer on the main thread with support for Hindi,
 * English, Hinglish hints, partial transcripts, RMS audio levels, and on-device
 * recognition when supported by the device.
 */
class SpeechRecognizerManager(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var recognizer: SpeechRecognizer? = null
    private var usingOnDeviceRecognizer = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var onFinalResultCallback: ((String) -> Unit)? = null
    private var onErrorCallback: ((Int, String) -> Unit)? = null

    /**
     * Checks whether any speech recognition service is available on this device.
     */
    fun isRecognitionAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(appContext) || isOnDeviceAvailable()
    }

    /**
     * Checks whether Android 12+ on-device speech recognition is supported.
     */
    fun isOnDeviceAvailable(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
    }

    /**
     * Starts speech recognition for the selected language and offline preference.
     */
    fun startListening(
        language: AssistantLanguage,
        preferOffline: Boolean,
        onFinalResult: (String) -> Unit,
        onError: (Int, String) -> Unit
    ) {
        runOnMain {
            if (!isRecognitionAvailable()) {
                val msg = "Is device par koi Speech Recognition service available nahi hai."
                _lastError.value = msg
                _isListening.value = false
                onError(SpeechRecognizer.ERROR_CLIENT, msg)
                return@runOnMain
            }

            onFinalResultCallback = onFinalResult
            onErrorCallback = onError
            _lastError.value = null
            _partialTranscript.value = ""
            _rmsLevel.value = 0f

            val wantOnDevice = preferOffline && isOnDeviceAvailable()
            ensureRecognizer(wantOnDevice)

            val intent = buildRecognizerIntent(language, preferOffline)
            try {
                _isListening.value = true
                recognizer?.startListening(intent)
            } catch (ex: Exception) {
                _isListening.value = false
                val msg = "Speech recognizer start nahi ho paya: ${ex.message ?: "unknown error"}"
                _lastError.value = msg
                onError(SpeechRecognizer.ERROR_CLIENT, msg)
            }
        }
    }

    /**
     * Gracefully stops active listening and requests final recognition results.
     */
    fun stopListening() {
        runOnMain {
            _isListening.value = false
            _rmsLevel.value = 0f
            runCatching { recognizer?.stopListening() }
        }
    }

    /**
     * Immediately cancels active recognition without waiting for a result.
     */
    fun cancel() {
        runOnMain {
            _isListening.value = false
            _partialTranscript.value = ""
            _rmsLevel.value = 0f
            runCatching { recognizer?.cancel() }
        }
    }

    /**
     * Clears the last surfaced error message.
     */
    fun clearError() {
        _lastError.value = null
    }

    /**
     * Releases the underlying SpeechRecognizer resources.
     */
    fun destroy() {
        runOnMain {
            _isListening.value = false
            _rmsLevel.value = 0f
            runCatching { recognizer?.destroy() }
            recognizer = null
            onFinalResultCallback = null
            onErrorCallback = null
        }
    }

    private fun ensureRecognizer(useOnDevice: Boolean) {
        if (recognizer != null && usingOnDeviceRecognizer == useOnDevice) {
            runCatching { recognizer?.cancel() }
            return
        }

        runCatching { recognizer?.destroy() }
        recognizer = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            usingOnDeviceRecognizer = true
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } else {
            usingOnDeviceRecognizer = false
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }
        recognizer?.setRecognitionListener(createRecognitionListener())
    }

    private fun buildRecognizerIntent(
        language: AssistantLanguage,
        preferOffline: Boolean
    ): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)

            if (language == AssistantLanguage.HINGLISH) {
                // Allow mixed Hindi + English utterances naturally
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            }
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
        }
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _isListening.value = true
                _lastError.value = null
            }

            override fun onBeginningOfSpeech() {
                _isListening.value = true
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Typical SpeechRecognizer RMS ranges roughly from -2 dB to +10 dB
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                _rmsLevel.value = normalized
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _rmsLevel.value = 0f
            }

            override fun onError(error: Int) {
                _isListening.value = false
                _rmsLevel.value = 0f
                val message = mapErrorToMessage(error)
                _lastError.value = message
                onErrorCallback?.invoke(error, message)
            }

            override fun onResults(results: Bundle?) {
                _isListening.value = false
                _rmsLevel.value = 0f
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val bestText = matches?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                _partialTranscript.value = ""
                if (bestText.isNotEmpty()) {
                    _lastError.value = null
                    onFinalResultCallback?.invoke(bestText)
                } else {
                    val msg = "Koi clear awaaz samajh nahi aayi. Dobara try karein."
                    _lastError.value = msg
                    onErrorCallback?.invoke(SpeechRecognizer.ERROR_NO_MATCH, msg)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull { it.isNotBlank() }
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    _partialTranscript.value = partial
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        }
    }

    private fun mapErrorToMessage(errorCode: Int): String {
        return when (errorCode) {
            SpeechRecognizer.ERROR_AUDIO -> "Microphone audio capture error."
            SpeechRecognizer.ERROR_CLIENT -> "Speech client error."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required hai."
            SpeechRecognizer.ERROR_NETWORK -> "Network error: internet ya offline speech pack check karein."
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout: speech service respond nahi kar rahi."
            SpeechRecognizer.ERROR_NO_MATCH -> "Awaaz samajh nahi aayi, dobara boliye Boss."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy hai, ek second baad try karein."
            SpeechRecognizer.ERROR_SERVER -> "Speech server error aaya."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Koi awaaz nahi mili (speech timeout)."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Selected language is device par supported nahi hai."
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Selected language pack offline available nahi hai."
            else -> "Speech recognition error ($errorCode)."
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
