package com.rebyb.vokey.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.rebyb.vokey.MainActivity
import com.rebyb.vokey.R
import com.rebyb.vokey.RebyBVokeyApp
import com.rebyb.vokey.ai.AIClient
import com.rebyb.vokey.ai.AIResult
import com.rebyb.vokey.ai.CameraCaptureTools
import com.rebyb.vokey.ai.Phase2PhoneAndSystemTools
import com.rebyb.vokey.audio.BluetoothAutoStartCoordinator
import com.rebyb.vokey.conversation.CallVoiceDecision
import com.rebyb.vokey.conversation.VoiceCommandClassifier
import com.rebyb.vokey.conversation.VoiceControlAction
import com.rebyb.vokey.speech.ActivationSoundPlayer
import com.rebyb.vokey.speech.SherpaTtsEngine
import com.rebyb.vokey.speech.SpeechRecognizerManager
import com.rebyb.vokey.speech.TextToSpeechManager
import com.rebyb.vokey.speech.TtsVoiceOption
import com.rebyb.vokey.ui.AssistantStatus
import com.rebyb.vokey.ui.ConversationMode
import com.rebyb.vokey.ui.MessageRole
import com.rebyb.vokey.ui.WakeWordEngine
import com.rebyb.vokey.wakeword.SherpaKwsDetector
import com.rebyb.vokey.wakeword.SherpaSpeakerVerifier
import com.rebyb.vokey.wakeword.VoiceVerificationResult
import com.rebyb.vokey.wakeword.VoiceprintMath
import com.rebyb.vokey.wakeword.WakeWordDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Snapshot of live assistant runtime state emitted by VoiceAssistantService.
 */
data class VoiceServiceState(
    val isServiceRunning: Boolean = false,
    val status: AssistantStatus = AssistantStatus.SLEEPING,
    val isWakeWordStandby: Boolean = false,
    val isInActiveConversation: Boolean = false,
    val partialTranscript: String = "",
    val rmsLevel: Float = 0f,
    val errorMessage: String? = null,
    val wakeDiagnostic: String? = null,
    val isTtsSpeaking: Boolean = false,
    val availableVoices: List<TtsVoiceOption> = emptyList(),
    val activeVoiceLabel: String = "Initializing TTS..."
)

/**
 * Microphone foreground service that manages offline wake-word detection,
 * speech recognition, and TTS output while the screen is OFF.
 * Must be started explicitly while the app is visible (Android 14+ rule).
 */
class VoiceAssistantService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): VoiceAssistantService = this@VoiceAssistantService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var app: RebyBVokeyApp
    private lateinit var speechRecognizerManager: SpeechRecognizerManager
    private lateinit var textToSpeechManager: TextToSpeechManager
    private lateinit var wakeWordDetector: WakeWordDetector
    private lateinit var sherpaKwsDetector: SherpaKwsDetector
    private lateinit var sherpaSpeakerVerifier: SherpaSpeakerVerifier
    private lateinit var notificationManager: NotificationManager
    private lateinit var aiClient: AIClient

    private var wakeLock: PowerManager.WakeLock? = null
    private var aiJob: Job? = null
    private var consecutiveSilenceTurns = 0
    private var lastNotificationTitle = "RebyB Vokey Active"
    private var lastNotificationContent = "Voice assistant active"
    @Volatile
    private var releaseMicAfterCurrentSpeech = false
    @Volatile
    private var incomingCallPromptActive = false
    private var callStateGuardCallback: Any? = null

    private val isForegroundStarted = MutableStateFlow(false)
    private val isArmed = MutableStateFlow(false)
    private val isInActiveConversation = MutableStateFlow(false)
    private val isThinking = MutableStateFlow(false)
    private val serviceError = MutableStateFlow<String?>(null)

    private val _state = MutableStateFlow(VoiceServiceState())
    val state: StateFlow<VoiceServiceState> = _state.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        app = application as RebyBVokeyApp
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        speechRecognizerManager = SpeechRecognizerManager(this)
        val sherpaEngine = SherpaTtsEngine(this, app.sherpaTtsModelManager, app.audioManagerController)
        textToSpeechManager = TextToSpeechManager(this, app.audioManagerController, sherpaEngine)
        wakeWordDetector = WakeWordDetector()
        sherpaKwsDetector = SherpaKwsDetector()
        sherpaSpeakerVerifier = SherpaSpeakerVerifier(app.sherpaWakeModelManager, app.voiceEnrollmentManager)
        aiClient = AIClient(
            memoryManager = app.memoryManager,
            toolExecutor = app.aiToolExecutor,
            personaManager = app.personaManager
        )
        app.aiToolExecutor.setOnCallInitiatedListener {
            releaseMicAfterCurrentSpeech = true
        }

        ensureNotificationChannel()
        observeEngineStates()
        observeBluetoothRouting()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAssistantSession()
                return START_NOT_STICKY
            }

            ACTION_TRIGGER_COMMAND -> {
                if (promoteToForeground()) {
                    triggerCommandNow()
                }
                return START_NOT_STICKY
            }

            ACTION_INCOMING_CALL_ANNOUNCE -> {
                val callerName = intent.getStringExtra(EXTRA_CALLER_NAME).orEmpty().ifBlank { "ek unknown caller" }
                val callerNumber = intent.getStringExtra(EXTRA_CALLER_NUMBER).orEmpty()
                if (promoteToForeground()) {
                    handleIncomingCallAnnouncement(callerName, callerNumber)
                }
                return START_NOT_STICKY
            }

            ACTION_RESTORE_NOTIFICATION -> {
                restoreActiveListeningNotification()
                return START_NOT_STICKY
            }

            ACTION_START, ACTION_AUTO_START_BLUETOOTH, null -> {
                val fromBt = intent?.action == ACTION_AUTO_START_BLUETOOTH
                val btLabel = intent?.getStringExtra(EXTRA_BT_DEVICE_LABEL).orEmpty().ifBlank { "Bluetooth Headset" }
                if (fromBt && isForegroundStarted.value && isListeningSessionActive()) {
                    return START_NOT_STICKY
                }
                if (promoteToForeground(fromBtAutoStart = fromBt, btDeviceLabel = btLabel)) {
                    startAssistantSession()
                }
                return START_NOT_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        isServiceActive = false
        isArmed.value = false
        isInActiveConversation.value = false
        isThinking.value = false
        isForegroundStarted.value = false
        mainHandler.removeCallbacksAndMessages(null)
        aiJob?.cancel()
        app.bluetoothAudioManager.setOnRoutingChangedListener(null)
        app.aiToolExecutor.setOnCallInitiatedListener(null)
        unregisterCallStateGuard()
        app.bluetoothAudioManager.restoreNormalAudioRoute()
        releaseWakeLock()
        wakeWordDetector.release()
        sherpaKwsDetector.release()
        sherpaSpeakerVerifier.release()
        speechRecognizerManager.destroy()
        textToSpeechManager.destroy()
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Speaks a sample Hindi phrase from Settings to test voice, rate, and pitch.
     */
    fun speakVoiceSample() {
        val settings = app.settingsManager.settings.value
        val persona = app.personaManager.activePersona()
        val useCommRoute = app.bluetoothAudioManager.activateAssistantAudioRoute(settings.preferBluetoothAudio)
        textToSpeechManager.speak(
            text = persona.wakeGreeting,
            settings = settings,
            useCommunicationRoute = useCommRoute
        )
    }

    /**
     * Interrupts any ongoing TTS playback.
     */
    fun stopTts() {
        textToSpeechManager.stop()
    }

    /**
     * Refreshes installed TTS voices using current user settings.
     */
    fun refreshTtsVoices() {
        textToSpeechManager.refreshVoices(app.settingsManager.settings.value)
    }

    /**
     * Clears surfaced speech/service error messages.
     */
    fun clearError() {
        serviceError.value = null
        speechRecognizerManager.clearError()
    }

    /**
     * Starts wake-word standby (if offline model is ready) or direct command listening.
     */
    fun startAssistantSession() {
        if (!hasMicPermission()) {
            serviceError.value = "Microphone permission granted nahi hai."
            stopAssistantSession()
            return
        }

        clearError()
        acquireWakeLock()
        consecutiveSilenceTurns = 0

        val settings = app.settingsManager.settings.value
        app.bluetoothAudioManager.activateAssistantAudioRoute(settings.preferBluetoothAudio)

        if (hasReadyWakeEngine(settings)) {
            isArmed.value = true
            isInActiveConversation.value = false
            startWakeWordStandby()
        } else {
            isArmed.value = false
            isInActiveConversation.value = settings.conversationMode == ConversationMode.CONTINUOUS
            startCommandRecognition()
        }
    }

    /**
     * Interrupts wake-word/TTS and starts command speech recognition immediately.
     */
    fun triggerCommandNow() {
        if (!hasMicPermission()) {
            serviceError.value = "Microphone permission granted nahi hai."
            return
        }
        clearError()
        acquireWakeLock()
        consecutiveSilenceTurns = 0
        isInActiveConversation.value =
            app.settingsManager.settings.value.conversationMode == ConversationMode.CONTINUOUS
        startCommandRecognition()
    }

    /**
     * Stops all audio capture/playback, releases wake lock, and leaves foreground mode.
     */
    fun stopAssistantSession() {
        isArmed.value = false
        isInActiveConversation.value = false
        isThinking.value = false
        consecutiveSilenceTurns = 0
        releaseMicAfterCurrentSpeech = false
        incomingCallPromptActive = false
        unregisterCallStateGuard()
        mainHandler.removeCallbacksAndMessages(null)
        aiJob?.cancel()
        aiJob = null
        wakeWordDetector.stop()
        sherpaKwsDetector.stop()
        speechRecognizerManager.cancel()
        textToSpeechManager.stop()
        app.bluetoothAudioManager.restoreNormalAudioRoute()
        releaseWakeLock()
        isServiceActive = false
        isForegroundStarted.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun handleIncomingCallAnnouncement(callerName: String, callerNumber: String) {
        val btStatus = app.bluetoothAudioManager.refreshStatus()
        if (!btStatus.isConnected || !btStatus.hasBluetoothSpeaker) {
            if (!isArmed.value) stopAssistantSession()
            return
        }

        val restoreWakeStandbyAfterCall = isArmed.value && hasReadyWakeEngine(app.settingsManager.settings.value)
        incomingCallPromptActive = true
        consecutiveSilenceTurns = 0
        aiJob?.cancel()
        isThinking.value = false
        wakeWordDetector.stop()
        sherpaKwsDetector.stop()
        speechRecognizerManager.cancel()
        textToSpeechManager.stop()

        clearError()
        acquireWakeLock()

        val settings = app.settingsManager.settings.value
        val useCommRoute = app.bluetoothAudioManager.activateAssistantAudioRoute(preferBluetooth = true)

        registerCallStateGuard { callState ->
            if (!incomingCallPromptActive) return@registerCallStateGuard
            if (callState == TelephonyManager.CALL_STATE_OFFHOOK) {
                // User manually answered via phone/headset: immediately yield audio to call
                incomingCallPromptActive = false
                unregisterCallStateGuard()
                stopAssistantSession()
            } else if (callState == TelephonyManager.CALL_STATE_IDLE) {
                // Caller hung up: stop prompting silently
                incomingCallPromptActive = false
                unregisterCallStateGuard()
                speechRecognizerManager.cancel()
                textToSpeechManager.stop()
                restoreAfterIncomingCall(restoreWakeStandbyAfterCall)
            }
        }

        val prompt = "Boss, $callerName ka call aa raha hai. Call uthana hai ya kaat dein?"
        app.conversationManager.addMessage(MessageRole.ASSISTANT, prompt)
        textToSpeechManager.speak(
            text = prompt,
            settings = settings,
            useCommunicationRoute = useCommRoute
        ) {
            if (!incomingCallPromptActive || !isForegroundStarted.value) return@speak
            if (!hasMicPermission()) {
                incomingCallPromptActive = false
                unregisterCallStateGuard()
                restoreAfterIncomingCall(restoreWakeStandbyAfterCall)
                return@speak
            }

            // Turn on AI assistant voice listening for Boss's answer/reject or follow-up command
            val latestSettings = app.settingsManager.settings.value
            speechRecognizerManager.startListening(
                language = latestSettings.language,
                preferOffline = latestSettings.preferOfflineSpeech,
                onFinalResult = { recognizedText ->
                    if (!incomingCallPromptActive) return@startListening
                    incomingCallPromptActive = false
                    unregisterCallStateGuard()

                    val historyBeforeTurn = app.conversationManager.messages.value
                    app.conversationManager.addMessage(MessageRole.USER, recognizedText)

                    when (VoiceCommandClassifier.classifyCallDecision(recognizedText)) {
                        CallVoiceDecision.ANSWER -> {
                            app.aiToolExecutor.dispatchCallDecisionBroadcast("answer", callerName, callerNumber)
                            app.contactsHelper.answerRingingCall()
                            val ack = "Theek hai boss, call utha rahi hoon!"
                            app.conversationManager.addMessage(MessageRole.ASSISTANT, ack)
                            textToSpeechManager.speak(ack, latestSettings, useCommRoute) {
                                stopAssistantSession()
                            }
                        }

                        CallVoiceDecision.REJECT -> {
                            app.aiToolExecutor.dispatchCallDecisionBroadcast("reject", callerName, callerNumber)
                            app.contactsHelper.endRingingCall()
                            val ack = "Theek hai boss, call kaat di hai."
                            app.conversationManager.addMessage(MessageRole.ASSISTANT, ack)
                            textToSpeechManager.speak(ack, latestSettings, useCommRoute) {
                                restoreAfterIncomingCall(restoreWakeStandbyAfterCall)
                            }
                        }

                        CallVoiceDecision.AI_QUERY -> {
                            // Boss asked something else — keep AI assistant active
                            isInActiveConversation.value =
                                latestSettings.conversationMode == ConversationMode.CONTINUOUS
                            processAiTurn(
                                userText = recognizedText,
                                historySnapshot = historyBeforeTurn,
                                settings = latestSettings,
                                useCommRoute = useCommRoute
                            )
                        }
                    }
                },
                onError = { _, _ ->
                    // On silence or timeout, do nothing to the call and quietly restore prior state
                    if (!incomingCallPromptActive) return@startListening
                    incomingCallPromptActive = false
                    unregisterCallStateGuard()
                    speechRecognizerManager.clearError()
                    restoreAfterIncomingCall(restoreWakeStandbyAfterCall)
                }
            )
        }
    }

    private fun restoreAfterIncomingCall(restoreWakeStandby: Boolean) {
        if (restoreWakeStandby && isForegroundStarted.value) {
            isArmed.value = true
            isInActiveConversation.value = false
            startWakeWordStandby()
        } else {
            stopAssistantSession()
        }
    }

    @Suppress("DEPRECATION")
    private fun registerCallStateGuard(onStateChanged: (Int) -> Unit) {
        unregisterCallStateGuard()
        if (!app.contactsHelper.hasReadPhoneStatePermission()) return
        val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    mainHandler.post { onStateChanged(state) }
                }
            }
            if (runCatching { tm.registerTelephonyCallback(mainExecutor, callback) }.isSuccess) {
                callStateGuardCallback = callback
            }
        } else {
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    mainHandler.post { onStateChanged(state) }
                }
            }
            if (runCatching { tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }.isSuccess) {
                callStateGuardCallback = listener
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun unregisterCallStateGuard() {
        val registered = callStateGuardCallback ?: return
        callStateGuardCallback = null
        val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && registered is TelephonyCallback) {
            runCatching { tm.unregisterTelephonyCallback(registered) }
        } else if (registered is PhoneStateListener) {
            runCatching { tm.listen(registered, PhoneStateListener.LISTEN_NONE) }
        }
    }

    private fun promoteToForeground(
        fromBtAutoStart: Boolean = false,
        btDeviceLabel: String = "Bluetooth Headset"
    ): Boolean {
        if (!hasMicPermission()) {
            serviceError.value = "Foreground microphone service start karne ke liye RECORD_AUDIO chahiye."
            stopSelf()
            return false
        }

        if (isForegroundStarted.value) {
            isServiceActive = true
            return true
        }

        return try {
            val notification = buildNotification(
                title = "RebyB Vokey Active",
                content = "Listening for \"${app.settingsManager.settings.value.wakeWord}\"..."
            )
            postForegroundNotification(notification)
            isForegroundStarted.value = true
            isServiceActive = true
            true
        } catch (ex: Exception) {
            isForegroundStarted.value = false
            isServiceActive = false
            if (fromBtAutoStart) {
                BluetoothAutoStartCoordinator.postTapToStartNotification(this, btDeviceLabel)
            } else {
                serviceError.value = "Foreground service start nahi ho paya: ${ex.message ?: "restricted by Android"}"
            }
            stopSelf()
            false
        }
    }

    private fun hasReadyWakeEngine(settings: com.rebyb.vokey.ui.AssistantSettings): Boolean {
        val voskReady = app.wakeWordModelManager.getReadyModelDir() != null
        val neuralReady = settings.wakeWordEngine == WakeWordEngine.SHERPA_NEURAL &&
            app.sherpaWakeModelManager.getReadyKwsFiles() != null
        return voskReady || neuralReady
    }

    private fun buildVoiceCandidateVerifier(
        settings: com.rebyb.vokey.ui.AssistantSettings
    ): ((ShortArray) -> VoiceVerificationResult)? {
        if (!settings.requireEnrolledVoiceMatch) return null
        val enrolledProfile = app.voiceEnrollmentManager.profile.value
        val hasSpeakerFile = app.sherpaWakeModelManager.getReadySpeakerModelFile() != null &&
            app.voiceEnrollmentManager.loadEnrolledPcmFiles().isNotEmpty()
        if (!hasSpeakerFile && enrolledProfile == null) return null

        // Pre-warm neural speaker verifier off the Main Thread
        if (hasSpeakerFile) {
            serviceScope.launch(Dispatchers.IO) {
                sherpaSpeakerVerifier.isReadyAndEnrolled()
            }
        }

        return { trimmedPcm ->
            val neuralVerdict = if (hasSpeakerFile && sherpaSpeakerVerifier.isReadyAndEnrolled()) {
                sherpaSpeakerVerifier.verifyCandidatePcm(trimmedPcm, settings.voiceMatchThreshold)
            } else {
                null
            }
            if (neuralVerdict != null) {
                neuralVerdict
            } else if (enrolledProfile != null) {
                val candPrint = VoiceprintMath.extractVoiceprint(trimmedPcm)
                val sim = VoiceprintMath.similarityScore(enrolledProfile.averageVoiceprint, candPrint)
                val threshold = (settings.voiceMatchThreshold + 0.12f).coerceIn(0.45f, 0.85f)
                VoiceVerificationResult(
                    accepted = sim >= threshold,
                    score = sim,
                    method = "Acoustic Voiceprint",
                    reason = if (sim >= threshold) null else "Voiceprint mismatch (${String.format("%.2f", sim)} < ${String.format("%.2f", threshold)})"
                )
            } else {
                VoiceVerificationResult(true, 1.0f, "None")
            }
        }
    }

    private fun startWakeWordStandby() {
        val settings = app.settingsManager.settings.value
        if (!isArmed.value || !hasMicPermission() || !hasReadyWakeEngine(settings)) return

        wakeWordDetector.stop()
        sherpaKwsDetector.stop()
        speechRecognizerManager.cancel()

        val btMic = app.bluetoothAudioManager.preferredBluetoothMicDevice(settings.preferBluetoothAudio)
        val roomNoiseFloor = app.voiceEnrollmentManager.profile.value?.roomNoiseFloorRms ?: 0.01f
        val candidateVerifier = buildVoiceCandidateVerifier(settings)

        isInActiveConversation.value = false
        consecutiveSilenceTurns = 0

        val onDetected: () -> Unit = onDetected@{
            if (!isArmed.value) return@onDetected
            ActivationSoundPlayer.playChime()
            val persona = app.personaManager.activePersona()
            val greeting = persona.wakeGreeting.ifBlank { "Haan boss, main sun rahi hoon, boliye!" }
            app.conversationManager.addMessage(MessageRole.ASSISTANT, greeting)
            val latestSettings = app.settingsManager.settings.value
            isInActiveConversation.value =
                latestSettings.conversationMode == ConversationMode.CONTINUOUS
            consecutiveSilenceTurns = 0
            val activeComm = app.bluetoothAudioManager.activateAssistantAudioRoute(
                latestSettings.preferBluetoothAudio
            )
            textToSpeechManager.speak(
                text = greeting,
                settings = latestSettings,
                useCommunicationRoute = activeComm
            ) {
                if (isArmed.value && isForegroundStarted.value) {
                    startCommandRecognition()
                }
            }
        }

        val kwsFiles = if (settings.wakeWordEngine == WakeWordEngine.SHERPA_NEURAL) {
            app.sherpaWakeModelManager.getReadyKwsFiles()
        } else {
            null
        }

        if (kwsFiles != null) {
            sherpaKwsDetector.start(
                modelFiles = kwsFiles,
                wakeWord = settings.wakeWord,
                boostingScore = settings.kwsBoostingScore,
                triggerThreshold = settings.kwsTriggerThreshold,
                roomNoiseFloorRms = roomNoiseFloor,
                preferredInputDevice = btMic,
                candidateVerifier = candidateVerifier,
                onInitFailed = {
                    val voskFallbackDir = app.wakeWordModelManager.getReadyModelDir()
                    if (voskFallbackDir != null && isArmed.value && isForegroundStarted.value) {
                        wakeWordDetector.start(
                            modelDir = voskFallbackDir,
                            wakeWord = settings.wakeWord,
                            sensitivity = settings.wakeWordSensitivity,
                            roomNoiseFloorRms = roomNoiseFloor,
                            preferredInputDevice = btMic,
                            candidateVerifier = candidateVerifier,
                            onWakeWordDetected = onDetected
                        )
                    }
                },
                onWakeWordDetected = onDetected
            )
        } else {
            val voskDir = app.wakeWordModelManager.getReadyModelDir() ?: return
            wakeWordDetector.start(
                modelDir = voskDir,
                wakeWord = settings.wakeWord,
                sensitivity = settings.wakeWordSensitivity,
                roomNoiseFloorRms = roomNoiseFloor,
                preferredInputDevice = btMic,
                candidateVerifier = candidateVerifier,
                onWakeWordDetected = onDetected
            )
        }
    }

    private fun startCommandRecognition() {
        if (textToSpeechManager.isSpeaking.value) {
            textToSpeechManager.stop()
        }
        aiJob?.cancel()
        isThinking.value = false
        wakeWordDetector.stop()
        sherpaKwsDetector.stop()

        val currentSettings = app.settingsManager.settings.value
        val useCommRoute = app.bluetoothAudioManager.activateAssistantAudioRoute(
            currentSettings.preferBluetoothAudio
        )
        speechRecognizerManager.startListening(
            language = currentSettings.language,
            preferOffline = currentSettings.preferOfflineSpeech,
            onFinalResult = { recognizedText ->
                consecutiveSilenceTurns = 0
                val historyBeforeTurn = app.conversationManager.messages.value
                app.conversationManager.addMessage(MessageRole.USER, recognizedText)

                when (VoiceCommandClassifier.classifyControlAction(recognizedText)) {
                    VoiceControlAction.STOP_SERVICE -> {
                        isArmed.value = false
                        isInActiveConversation.value = false
                        val bye = "Theek hai boss, listening band kar rahi hoon."
                        app.conversationManager.addMessage(MessageRole.ASSISTANT, bye)
                        textToSpeechManager.speak(bye, currentSettings, useCommRoute) {
                            stopAssistantSession()
                        }
                        return@startListening
                    }

                    VoiceControlAction.SLEEP_TO_STANDBY -> {
                        isInActiveConversation.value = false
                        val hasWakeModel = hasReadyWakeEngine(app.settingsManager.settings.value)
                        if (isArmed.value && hasWakeModel) {
                            val standbyMsg = "Theek hai boss, standby mode mein ja rahi hoon. Zaroorat ho toh ${currentSettings.wakeWord} boliyega."
                            app.conversationManager.addMessage(MessageRole.ASSISTANT, standbyMsg)
                            textToSpeechManager.speak(standbyMsg, currentSettings, useCommRoute) {
                                if (isArmed.value && isForegroundStarted.value) {
                                    startWakeWordStandby()
                                }
                            }
                        } else {
                            isArmed.value = false
                            val bye = "Theek hai boss, main sleep mode mein ja rahi hoon."
                            app.conversationManager.addMessage(MessageRole.ASSISTANT, bye)
                            textToSpeechManager.speak(bye, currentSettings, useCommRoute) {
                                stopAssistantSession()
                            }
                        }
                        return@startListening
                    }

                    VoiceControlAction.NONE -> Unit
                }

                processAiTurn(
                    userText = recognizedText,
                    historySnapshot = historyBeforeTurn,
                    settings = app.settingsManager.settings.value,
                    useCommRoute = useCommRoute
                )
            },
            onError = { errorCode, _ ->
                if (!isForegroundStarted.value) return@startListening
                val latestSettings = app.settingsManager.settings.value
                val isPermissionError = errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                val isSilenceError = errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
                    errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

                if (isPermissionError) {
                    stopAssistantSession()
                    return@startListening
                }

                if (isInActiveConversation.value &&
                    latestSettings.conversationMode == ConversationMode.CONTINUOUS &&
                    isSilenceError
                ) {
                    consecutiveSilenceTurns++
                    if (consecutiveSilenceTurns < MAX_SILENCE_RETRIES) {
                        speechRecognizerManager.clearError()
                        mainHandler.postDelayed({
                            if (isForegroundStarted.value && isInActiveConversation.value) {
                                startCommandRecognition()
                            }
                        }, 350L)
                        return@startListening
                    }
                }

                // Exit active conversation back to wake-word standby (if ready) or stop
                isInActiveConversation.value = false
                consecutiveSilenceTurns = 0
                if (isArmed.value && hasReadyWakeEngine(app.settingsManager.settings.value)) {
                    mainHandler.postDelayed({
                        if (isArmed.value && isForegroundStarted.value) {
                            startWakeWordStandby()
                        }
                    }, 450L)
                } else {
                    stopAssistantSession()
                }
            }
        )
    }

    private fun processAiTurn(
        userText: String,
        historySnapshot: List<com.rebyb.vokey.ui.ConversationMessage>,
        settings: com.rebyb.vokey.ui.AssistantSettings,
        useCommRoute: Boolean
    ) {
        aiJob?.cancel()
        isThinking.value = true
        releaseMicAfterCurrentSpeech = false

        val onReplyFinished: () -> Unit = {
            if (releaseMicAfterCurrentSpeech) {
                releaseMicAfterCurrentSpeech = false
                stopAssistantSession()
            } else if (isForegroundStarted.value) {
                val latestSettings = app.settingsManager.settings.value
                if (isInActiveConversation.value &&
                    latestSettings.conversationMode == ConversationMode.CONTINUOUS
                ) {
                    mainHandler.postDelayed({
                        if (isForegroundStarted.value && isInActiveConversation.value) {
                            startCommandRecognition()
                        }
                    }, 280L)
                } else {
                    isInActiveConversation.value = false
                    if (isArmed.value && hasReadyWakeEngine(app.settingsManager.settings.value)) {
                        startWakeWordStandby()
                    } else {
                        stopAssistantSession()
                    }
                }
            }
        }

        aiJob = serviceScope.launch {
            val sentenceBuffer = StringBuilder()
            val bufferLock = Any()
            var queuedAnySentence = false

            val result = aiClient.generateReply(
                settings = settings,
                history = historySnapshot,
                userInput = userText
            ) { chunk ->
                val readySentence = synchronized(bufferLock) {
                    sentenceBuffer.append(chunk)
                    extractReadySentenceLocked(sentenceBuffer)
                }
                if (readySentence != null) {
                    val mode = if (!queuedAnySentence) {
                        queuedAnySentence = true
                        TextToSpeech.QUEUE_FLUSH
                    } else {
                        TextToSpeech.QUEUE_ADD
                    }
                    textToSpeechManager.speak(
                        text = readySentence,
                        settings = app.settingsManager.settings.value,
                        useCommunicationRoute = useCommRoute,
                        queueMode = mode
                    )
                }
            }

            isThinking.value = false

            when (result) {
                is AIResult.Success -> {
                    val latestSpeechSettings = app.settingsManager.settings.value
                    val cleanReply = result.text.trim()
                    app.conversationManager.addMessage(MessageRole.ASSISTANT, cleanReply)
                    val trailing = synchronized(bufferLock) {
                        sentenceBuffer.toString().trim().also { sentenceBuffer.clear() }
                    }
                    if (trailing.isNotEmpty()) {
                        val mode = if (!queuedAnySentence) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                        textToSpeechManager.speak(
                            text = trailing,
                            settings = latestSpeechSettings,
                            useCommunicationRoute = useCommRoute,
                            queueMode = mode,
                            onDone = onReplyFinished
                        )
                    } else if (queuedAnySentence) {
                        textToSpeechManager.enqueueCompletionMarker(onReplyFinished)
                    } else {
                        onReplyFinished()
                    }
                }

                is AIResult.Failure -> {
                    serviceError.value = result.userMessage
                    app.conversationManager.addMessage(MessageRole.ASSISTANT, result.userMessage)
                    textToSpeechManager.speak(
                        text = result.userMessage,
                        settings = settings,
                        useCommunicationRoute = useCommRoute,
                        queueMode = TextToSpeech.QUEUE_FLUSH,
                        onDone = onReplyFinished
                    )
                }

                is AIResult.ToolCalls -> {
                    onReplyFinished()
                }
            }
        }
    }

    private fun extractReadySentenceLocked(buffer: StringBuilder): String? {
        if (buffer.length < 18) return null
        val terminators = charArrayOf('.', '!', '?', '\u0964', '\n')
        val idx = buffer.indexOfAny(terminators)
        if (idx < 0 || idx < 10) return null
        val sentence = buffer.substring(0, idx + 1).trim()
        buffer.delete(0, idx + 1)
        return sentence.takeIf { it.isNotBlank() }
    }

    private fun observeBluetoothRouting() {
        app.bluetoothAudioManager.setOnRoutingChangedListener {
            mainHandler.post {
                val settings = app.settingsManager.settings.value
                if (isForegroundStarted.value && isArmed.value && _state.value.isWakeWordStandby) {
                    app.bluetoothAudioManager.activateAssistantAudioRoute(settings.preferBluetoothAudio)
                    startWakeWordStandby()
                } else if (!isForegroundStarted.value) {
                    app.bluetoothAudioManager.restoreNormalAudioRoute()
                }
            }
        }
    }

    private fun observeEngineStates() {
        serviceScope.launch {
            combine(
                listOf(
                    isForegroundStarted,
                    isArmed,
                    isInActiveConversation,
                    isThinking,
                    speechRecognizerManager.isListening,
                    wakeWordDetector.isListening,
                    sherpaKwsDetector.isListening,
                    textToSpeechManager.isSpeaking
                )
            ) { values ->
                val fgRunning = values[0]
                val armed = values[1]
                val inConversation = values[2]
                val thinking = values[3]
                val speechListening = values[4]
                val wakeListening = values[5] || values[6]
                val speaking = values[7]
                EngineFlags(fgRunning, armed, inConversation, thinking, speechListening, wakeListening, speaking)
            }.collect { flags ->
                val status = when {
                    flags.thinking -> AssistantStatus.THINKING
                    flags.speaking -> AssistantStatus.SPEAKING
                    flags.speechListening || flags.wakeListening || flags.armed || flags.inConversation ->
                        AssistantStatus.LISTENING
                    else -> AssistantStatus.SLEEPING
                }
                val standby = flags.wakeListening && !flags.speechListening && !flags.speaking && !flags.thinking
                updateState(
                    status = status,
                    isServiceRunning = flags.fgRunning,
                    isWakeWordStandby = standby,
                    isInActiveConversation = flags.inConversation,
                    isTtsSpeaking = flags.speaking
                )
                if (flags.fgRunning) {
                    updateNotificationForStatus(status, standby, flags.inConversation)
                }
            }
        }

        serviceScope.launch {
            speechRecognizerManager.partialTranscript.collect { partial ->
                _state.value = _state.value.copy(partialTranscript = partial)
            }
        }

        serviceScope.launch {
            combine(
                speechRecognizerManager.isListening,
                speechRecognizerManager.rmsLevel,
                wakeWordDetector.rmsLevel,
                sherpaKwsDetector.rmsLevel
            ) { speechActive, speechRms, wakeRms, kwsRms ->
                if (speechActive) speechRms else maxOf(wakeRms, kwsRms)
            }.collect { rms ->
                _state.value = _state.value.copy(rmsLevel = rms)
            }
        }

        serviceScope.launch {
            combine(
                serviceError,
                speechRecognizerManager.lastError,
                wakeWordDetector.lastError,
                sherpaKwsDetector.lastError,
                textToSpeechManager.lastError
            ) { errs ->
                errs.firstOrNull { !it.isNullOrBlank() }
            }.collect { err ->
                _state.value = _state.value.copy(errorMessage = err)
            }
        }

        serviceScope.launch {
            combine(
                sherpaKwsDetector.lastRejection,
                wakeWordDetector.lastRejection
            ) { sherpaDiag, voskDiag ->
                if (app.settingsManager.settings.value.wakeWordEngine == WakeWordEngine.SHERPA_NEURAL) {
                    sherpaDiag ?: voskDiag
                } else {
                    voskDiag ?: sherpaDiag
                }
            }.collect { diag ->
                _state.value = _state.value.copy(wakeDiagnostic = diag)
            }
        }

        serviceScope.launch {
            combine(
                textToSpeechManager.availableVoices,
                textToSpeechManager.activeVoiceLabel
            ) { voices, activeLabel ->
                voices to activeLabel
            }.collect { (voices, activeLabel) ->
                _state.value = _state.value.copy(
                    availableVoices = voices,
                    activeVoiceLabel = activeLabel
                )
            }
        }
    }

    private fun updateState(
        status: AssistantStatus,
        isServiceRunning: Boolean,
        isWakeWordStandby: Boolean,
        isInActiveConversation: Boolean,
        isTtsSpeaking: Boolean
    ) {
        _state.value = _state.value.copy(
            isServiceRunning = isServiceRunning,
            status = status,
            isWakeWordStandby = isWakeWordStandby,
            isInActiveConversation = isInActiveConversation,
            isTtsSpeaking = isTtsSpeaking
        )
    }

    private fun postForegroundNotification(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var fgTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (Phase2PhoneAndSystemTools.hasLocationPermission(this)) {
                fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (CameraCaptureTools.hasCameraPermission(this)) {
                fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                fgTypes
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun isListeningSessionActive(): Boolean {
        return isArmed.value ||
            isInActiveConversation.value ||
            isThinking.value ||
            speechRecognizerManager.isListening.value ||
            wakeWordDetector.isListening.value ||
            textToSpeechManager.isSpeaking.value
    }

    private fun restoreActiveListeningNotification() {
        if (!isForegroundStarted.value || !isListeningSessionActive()) return
        val notification = buildNotification(lastNotificationTitle, lastNotificationContent)
        runCatching { postForegroundNotification(notification) }
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun updateNotificationForStatus(
        status: AssistantStatus,
        standby: Boolean,
        inConversation: Boolean
    ) {
        val wakeWord = app.settingsManager.settings.value.wakeWord
        val (title, content) = when {
            standby -> "RebyB Vokey • Standby" to "Screen OFF ready: say \"$wakeWord\""
            status == AssistantStatus.LISTENING && inConversation ->
                "RebyB Vokey • Continuous Chat" to "Boliye Boss (say \"Vokey sleep\" to end)"
            status == AssistantStatus.LISTENING -> "RebyB Vokey • Listening" to "Sun rahi hoon, boliye Boss..."
            status == AssistantStatus.SPEAKING -> "RebyB Vokey • Speaking" to "Jawaab bol rahi hoon..."
            status == AssistantStatus.THINKING -> "RebyB Vokey • Thinking" to "Soch rahi hoon..."
            else -> "RebyB Vokey Active" to "Voice assistant active"
        }
        val notification = buildNotification(title, content)
        val isCurrentlyPosted = runCatching {
            notificationManager.activeNotifications.any { it.id == NOTIFICATION_ID }
        }.getOrDefault(true)
        if (!isCurrentlyPosted && isListeningSessionActive()) {
            runCatching { postForegroundNotification(notification) }
        }
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(title: String, content: String): Notification {
        lastNotificationTitle = title
        lastNotificationContent = content

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, VoiceAssistantService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val restoreIntent = Intent(this, VoiceAssistantService::class.java).apply {
            action = ACTION_RESTORE_NOTIFICATION
        }
        val restorePending = PendingIntent.getService(
            this,
            2,
            restoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setDeleteIntent(restorePending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(0, "Stop Listening", stopPending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
            .apply {
                flags = flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            }
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "RebyB Vokey Active Listening",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Keeps RebyB Vokey running in the background while listening."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        val current = wakeLock
        if (current != null && current.isHeld) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
        }
        // Hold partial wake lock with a bounded 30-minute safety timeout while active
        runCatching { lock.acquire(30 * 60 * 1000L) }
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        wakeLock = null
        runCatching {
            if (lock.isHeld) {
                lock.release()
            }
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private data class EngineFlags(
        val fgRunning: Boolean,
        val armed: Boolean,
        val inConversation: Boolean,
        val thinking: Boolean,
        val speechListening: Boolean,
        val wakeListening: Boolean,
        val speaking: Boolean
    )

    companion object {
        private const val CHANNEL_ID = "rebyb_vokey_mic_channel_v2"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TAG = "RebyBVokey:MicWakeLock"
        private const val MAX_SILENCE_RETRIES = 2

        @Volatile
        var isServiceActive: Boolean = false
            private set

        const val ACTION_START = "com.rebyb.vokey.action.START"
        const val ACTION_AUTO_START_BLUETOOTH = "com.rebyb.vokey.action.AUTO_START_BLUETOOTH"
        const val ACTION_STOP = "com.rebyb.vokey.action.STOP"
        const val ACTION_TRIGGER_COMMAND = "com.rebyb.vokey.action.TRIGGER_COMMAND"
        const val ACTION_INCOMING_CALL_ANNOUNCE = "com.rebyb.vokey.action.INCOMING_CALL_ANNOUNCE"
        const val ACTION_RESTORE_NOTIFICATION = "com.rebyb.vokey.action.RESTORE_NOTIFICATION"
        private const val EXTRA_CALLER_NAME = "extra_caller_name"
        private const val EXTRA_CALLER_NUMBER = "extra_caller_number"
        private const val EXTRA_BT_DEVICE_LABEL = "extra_bt_device_label"

        fun startIntent(context: Context): Intent =
            Intent(context, VoiceAssistantService::class.java).apply { action = ACTION_START }

        fun autoStartFromBluetoothIntent(context: Context, deviceLabel: String): Intent =
            Intent(context, VoiceAssistantService::class.java).apply {
                action = ACTION_AUTO_START_BLUETOOTH
                putExtra(EXTRA_BT_DEVICE_LABEL, deviceLabel)
            }

        fun stopIntent(context: Context): Intent =
            Intent(context, VoiceAssistantService::class.java).apply { action = ACTION_STOP }

        fun triggerCommandIntent(context: Context): Intent =
            Intent(context, VoiceAssistantService::class.java).apply { action = ACTION_TRIGGER_COMMAND }

        fun incomingCallIntent(
            context: Context,
            callerName: String,
            callerNumber: String
        ): Intent = Intent(context, VoiceAssistantService::class.java).apply {
            action = ACTION_INCOMING_CALL_ANNOUNCE
            putExtra(EXTRA_CALLER_NAME, callerName)
            putExtra(EXTRA_CALLER_NUMBER, callerNumber)
        }
    }
}
