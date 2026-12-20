package com.rebyb.vokey.settings

import android.content.Context
import android.content.SharedPreferences
import com.rebyb.vokey.ai.RemoteModelParser
import com.rebyb.vokey.ui.AiConnectionStatus
import com.rebyb.vokey.ui.AiProviderType
import com.rebyb.vokey.ui.AssistantLanguage
import com.rebyb.vokey.ui.AssistantSettings
import com.rebyb.vokey.ui.ConversationMode
import com.rebyb.vokey.ui.VoicePreference
import com.rebyb.vokey.ui.WakeWordEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages persistent application settings via private SharedPreferences.
 * API credentials are entered by the user at runtime and never hardcoded.
 */
class SettingsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AssistantSettings> = _settings.asStateFlow()

    /**
     * Updates and persists all assistant settings atomically.
     */
    fun updateSettings(transform: (AssistantSettings) -> AssistantSettings) {
        val updated = transform(_settings.value)
        val sanitized = updated.copy(
            wakeWord = updated.wakeWord.trim().ifEmpty { "Max" },
            wakeWordSensitivity = updated.wakeWordSensitivity.coerceIn(0.2f, 1.0f),
            voiceMatchThreshold = updated.voiceMatchThreshold.coerceIn(0.25f, 0.85f),
            kwsTriggerThreshold = updated.kwsTriggerThreshold.coerceIn(0.05f, 0.55f),
            kwsBoostingScore = updated.kwsBoostingScore.coerceIn(1.0f, 3.5f),
            speechRate = updated.speechRate.coerceIn(0.6f, 1.6f),
            speechPitch = updated.speechPitch.coerceIn(0.7f, 1.4f),
            aiEndpoint = updated.aiEndpoint.trim(),
            aiApiKey = updated.aiApiKey.trim(),
            aiModel = if (updated.aiProvider == AiProviderType.OPENCODE) {
                RemoteModelParser.normalizeModelId(updated.aiModel)
            } else {
                updated.aiModel.trim()
            },
            aiTemperature = updated.aiTemperature.coerceIn(0.0f, 1.5f),
            maxContextTurns = updated.maxContextTurns.coerceIn(4, 30),
            imapHost = updated.imapHost.trim().ifEmpty { "imap.gmail.com" },
            imapPort = updated.imapPort.coerceIn(1, 65535),
            imapEmail = updated.imapEmail.trim(),
            imapAppPassword = updated.imapAppPassword.trim()
        )
        saveSettings(sanitized)
        _settings.value = sanitized
    }

    /**
     * Switches the AI provider preset and optionally fills its default endpoint and model.
     */
    fun selectAiProvider(provider: AiProviderType) {
        updateSettings { current ->
            if (provider == AiProviderType.CUSTOM) {
                current.copy(aiProvider = provider)
            } else {
                current.copy(
                    aiProvider = provider,
                    aiEndpoint = provider.defaultEndpoint,
                    aiModel = provider.defaultModel
                )
            }
        }
    }

    /**
     * Returns whether enough AI configuration is present to make API requests.
     */
    fun getAiConnectionStatus(current: AssistantSettings = _settings.value): AiConnectionStatus {
        val hasEndpoint = current.aiEndpoint.startsWith("http://") || current.aiEndpoint.startsWith("https://")
        val hasKey = current.aiApiKey.isNotBlank()
        val hasModel = current.aiModel.isNotBlank()
        return when {
            hasEndpoint && hasKey && hasModel -> AiConnectionStatus(
                isConfigured = true,
                label = "AI: ${current.aiProvider.label}"
            )
            !hasKey -> AiConnectionStatus(
                isConfigured = false,
                label = "AI: Key Needed"
            )
            else -> AiConnectionStatus(
                isConfigured = false,
                label = "AI: Check Setup"
            )
        }
    }

    private fun loadSettings(): AssistantSettings {
        val providerName = prefs.getString(KEY_AI_PROVIDER, AiProviderType.OPENAI_COMPATIBLE.name)
        val provider = AiProviderType.entries.firstOrNull { it.name == providerName }
            ?: AiProviderType.OPENAI_COMPATIBLE

        val langName = prefs.getString(KEY_LANGUAGE, AssistantLanguage.HINGLISH.name)
        val language = AssistantLanguage.entries.firstOrNull { it.name == langName }
            ?: AssistantLanguage.HINGLISH

        val voiceName = prefs.getString(KEY_VOICE_PREF, VoicePreference.SWEET_NEURAL.name)
        val voice = VoicePreference.entries.firstOrNull { it.name == voiceName }
            ?: VoicePreference.SWEET_NEURAL

        val wakeEngineName = prefs.getString(KEY_WAKE_ENGINE, WakeWordEngine.ENHANCED_VOSK.name)
        val wakeEngine = WakeWordEngine.entries.firstOrNull { it.name == wakeEngineName }
            ?: WakeWordEngine.ENHANCED_VOSK

        val modeName = prefs.getString(KEY_CONVERSATION_MODE, ConversationMode.CONTINUOUS.name)
        val mode = ConversationMode.entries.firstOrNull { it.name == modeName }
            ?: ConversationMode.CONTINUOUS

        var loadedVoiceMatch = prefs.getFloat(KEY_VOICE_MATCH_THRESHOLD, 0.45f)
        var loadedKwsTrigger = prefs.getFloat(KEY_KWS_TRIGGER_THRESHOLD, 0.15f)
        var loadedKwsBoost = prefs.getFloat(KEY_KWS_BOOSTING_SCORE, 2.2f)
        if (!prefs.getBoolean(KEY_WAKE_TUNING_V2_MIGRATED, false)) {
            if (loadedVoiceMatch >= 0.58f) loadedVoiceMatch = 0.45f
            if (loadedKwsTrigger >= 0.22f) loadedKwsTrigger = 0.15f
            if (loadedKwsBoost < 2.1f) loadedKwsBoost = 2.2f
            prefs.edit()
                .putFloat(KEY_VOICE_MATCH_THRESHOLD, loadedVoiceMatch)
                .putFloat(KEY_KWS_TRIGGER_THRESHOLD, loadedKwsTrigger)
                .putFloat(KEY_KWS_BOOSTING_SCORE, loadedKwsBoost)
                .putBoolean(KEY_WAKE_TUNING_V2_MIGRATED, true)
                .apply()
        }

        return AssistantSettings(
            wakeWord = prefs.getString(KEY_WAKE_WORD, "Max") ?: "Max",
            wakeWordSensitivity = prefs.getFloat(KEY_WAKE_SENSITIVITY, 0.65f),
            wakeWordEngine = wakeEngine,
            requireEnrolledVoiceMatch = prefs.getBoolean(KEY_REQUIRE_VOICE_MATCH, true),
            voiceMatchThreshold = loadedVoiceMatch.coerceIn(0.25f, 0.85f),
            kwsTriggerThreshold = loadedKwsTrigger.coerceIn(0.05f, 0.55f),
            kwsBoostingScore = loadedKwsBoost.coerceIn(1.0f, 3.5f),
            aiProvider = provider,
            aiEndpoint = prefs.getString(KEY_AI_ENDPOINT, provider.defaultEndpoint) ?: provider.defaultEndpoint,
            aiApiKey = prefs.getString(KEY_AI_API_KEY, "") ?: "",
            aiModel = prefs.getString(KEY_AI_MODEL, provider.defaultModel) ?: provider.defaultModel,
            customSystemPrompt = prefs.getString(KEY_AI_SYSTEM_PROMPT, "") ?: "",
            aiTemperature = prefs.getFloat(KEY_AI_TEMPERATURE, 0.7f),
            maxContextTurns = prefs.getInt(KEY_AI_MAX_CONTEXT, 14),
            enableAiMemory = prefs.getBoolean(KEY_ENABLE_AI_MEMORY, true),
            enableAiTools = prefs.getBoolean(KEY_ENABLE_AI_TOOLS, true),
            enableDeviceTools = prefs.getBoolean(KEY_ENABLE_DEVICE_TOOLS, true),
            enableMemoryTools = prefs.getBoolean(KEY_ENABLE_MEMORY_TOOLS, true),
            enableAutomationTool = prefs.getBoolean(KEY_ENABLE_AUTOMATION_TOOL, true),
            enableCallingTools = prefs.getBoolean(KEY_ENABLE_CALLING_TOOLS, true),
            enableSmsAndCallLogTools = prefs.getBoolean(KEY_ENABLE_SMS_CALLLOG_TOOLS, true),
            enableLocationAndWifiTools = prefs.getBoolean(KEY_ENABLE_LOCATION_WIFI_TOOLS, true),
            enableCameraTools = prefs.getBoolean(KEY_ENABLE_CAMERA_TOOLS, true),
            enableEmailTool = prefs.getBoolean(KEY_ENABLE_EMAIL_TOOL, true),
            imapHost = prefs.getString(KEY_IMAP_HOST, "imap.gmail.com") ?: "imap.gmail.com",
            imapPort = prefs.getInt(KEY_IMAP_PORT, 993),
            imapEmail = prefs.getString(KEY_IMAP_EMAIL, "") ?: "",
            imapAppPassword = prefs.getString(KEY_IMAP_APP_PASSWORD, "") ?: "",
            enableShellTool = prefs.getBoolean(KEY_ENABLE_SHELL_TOOL, false),
            enableCustomToolGroups = prefs.getBoolean(KEY_ENABLE_CUSTOM_TOOL_GROUPS, true),
            enableCallAnnouncer = prefs.getBoolean(KEY_ENABLE_CALL_ANNOUNCER, true),
            silenceRingtoneOnCallAnnounce = prefs.getBoolean(KEY_SILENCE_RINGTONE_ON_CALL, true),
            language = language,
            voicePreference = voice,
            selectedTtsVoiceName = prefs.getString(KEY_SELECTED_TTS_VOICE, "") ?: "",
            sherpaModelId = prefs.getString(KEY_SHERPA_MODEL_ID, "priyamvada") ?: "priyamvada",
            sherpaSpeakerId = prefs.getInt(KEY_SHERPA_SPEAKER_ID, 31),
            speechRate = prefs.getFloat(KEY_SPEECH_RATE, 0.96f),
            speechPitch = prefs.getFloat(KEY_SPEECH_PITCH, 1.12f),
            autoTransliterateHinglishForTts = prefs.getBoolean(KEY_AUTO_TRANSLITERATE_TTS, true),
            conversationMode = mode,
            preferBluetoothAudio = prefs.getBoolean(KEY_PREFER_BLUETOOTH, true),
            autoStartOnBluetoothConnect = prefs.getBoolean(KEY_AUTO_START_BT_CONNECT, false),
            autoStopOnBluetoothDisconnect = prefs.getBoolean(KEY_AUTO_STOP_BT_DISCONNECT, false),
            autoStartBluetoothDeviceAddress = prefs.getString(KEY_AUTO_START_BT_ADDR, "") ?: "",
            autoStartBluetoothDeviceName = prefs.getString(KEY_AUTO_START_BT_NAME, "") ?: "",
            preferOfflineSpeech = prefs.getBoolean(KEY_PREFER_OFFLINE_SPEECH, false)
        )
    }

    private fun saveSettings(settings: AssistantSettings) {
        prefs.edit()
            .putString(KEY_WAKE_WORD, settings.wakeWord)
            .putFloat(KEY_WAKE_SENSITIVITY, settings.wakeWordSensitivity)
            .putString(KEY_WAKE_ENGINE, settings.wakeWordEngine.name)
            .putBoolean(KEY_REQUIRE_VOICE_MATCH, settings.requireEnrolledVoiceMatch)
            .putFloat(KEY_VOICE_MATCH_THRESHOLD, settings.voiceMatchThreshold)
            .putFloat(KEY_KWS_TRIGGER_THRESHOLD, settings.kwsTriggerThreshold)
            .putFloat(KEY_KWS_BOOSTING_SCORE, settings.kwsBoostingScore)
            .putString(KEY_AI_PROVIDER, settings.aiProvider.name)
            .putString(KEY_AI_ENDPOINT, settings.aiEndpoint)
            .putString(KEY_AI_API_KEY, settings.aiApiKey)
            .putString(KEY_AI_MODEL, settings.aiModel)
            .putString(KEY_AI_SYSTEM_PROMPT, settings.customSystemPrompt)
            .putFloat(KEY_AI_TEMPERATURE, settings.aiTemperature)
            .putInt(KEY_AI_MAX_CONTEXT, settings.maxContextTurns)
            .putBoolean(KEY_ENABLE_AI_MEMORY, settings.enableAiMemory)
            .putBoolean(KEY_ENABLE_AI_TOOLS, settings.enableAiTools)
            .putBoolean(KEY_ENABLE_DEVICE_TOOLS, settings.enableDeviceTools)
            .putBoolean(KEY_ENABLE_MEMORY_TOOLS, settings.enableMemoryTools)
            .putBoolean(KEY_ENABLE_AUTOMATION_TOOL, settings.enableAutomationTool)
            .putBoolean(KEY_ENABLE_CALLING_TOOLS, settings.enableCallingTools)
            .putBoolean(KEY_ENABLE_SMS_CALLLOG_TOOLS, settings.enableSmsAndCallLogTools)
            .putBoolean(KEY_ENABLE_LOCATION_WIFI_TOOLS, settings.enableLocationAndWifiTools)
            .putBoolean(KEY_ENABLE_CAMERA_TOOLS, settings.enableCameraTools)
            .putBoolean(KEY_ENABLE_EMAIL_TOOL, settings.enableEmailTool)
            .putString(KEY_IMAP_HOST, settings.imapHost)
            .putInt(KEY_IMAP_PORT, settings.imapPort)
            .putString(KEY_IMAP_EMAIL, settings.imapEmail)
            .putString(KEY_IMAP_APP_PASSWORD, settings.imapAppPassword)
            .putBoolean(KEY_ENABLE_SHELL_TOOL, settings.enableShellTool)
            .putBoolean(KEY_ENABLE_CUSTOM_TOOL_GROUPS, settings.enableCustomToolGroups)
            .putBoolean(KEY_ENABLE_CALL_ANNOUNCER, settings.enableCallAnnouncer)
            .putBoolean(KEY_SILENCE_RINGTONE_ON_CALL, settings.silenceRingtoneOnCallAnnounce)
            .putString(KEY_LANGUAGE, settings.language.name)
            .putString(KEY_VOICE_PREF, settings.voicePreference.name)
            .putString(KEY_SELECTED_TTS_VOICE, settings.selectedTtsVoiceName)
            .putString(KEY_SHERPA_MODEL_ID, settings.sherpaModelId)
            .putInt(KEY_SHERPA_SPEAKER_ID, settings.sherpaSpeakerId)
            .putFloat(KEY_SPEECH_RATE, settings.speechRate)
            .putFloat(KEY_SPEECH_PITCH, settings.speechPitch)
            .putBoolean(KEY_AUTO_TRANSLITERATE_TTS, settings.autoTransliterateHinglishForTts)
            .putString(KEY_CONVERSATION_MODE, settings.conversationMode.name)
            .putBoolean(KEY_PREFER_BLUETOOTH, settings.preferBluetoothAudio)
            .putBoolean(KEY_AUTO_START_BT_CONNECT, settings.autoStartOnBluetoothConnect)
            .putBoolean(KEY_AUTO_STOP_BT_DISCONNECT, settings.autoStopOnBluetoothDisconnect)
            .putString(KEY_AUTO_START_BT_ADDR, settings.autoStartBluetoothDeviceAddress.trim())
            .putString(KEY_AUTO_START_BT_NAME, settings.autoStartBluetoothDeviceName.trim())
            .putBoolean(KEY_PREFER_OFFLINE_SPEECH, settings.preferOfflineSpeech)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_settings"
        private const val KEY_WAKE_WORD = "wake_word"
        private const val KEY_WAKE_SENSITIVITY = "wake_word_sensitivity"
        private const val KEY_WAKE_ENGINE = "wake_word_engine"
        private const val KEY_REQUIRE_VOICE_MATCH = "require_enrolled_voice_match"
        private const val KEY_VOICE_MATCH_THRESHOLD = "voice_match_threshold"
        private const val KEY_KWS_TRIGGER_THRESHOLD = "kws_trigger_threshold"
        private const val KEY_KWS_BOOSTING_SCORE = "kws_boosting_score"
        private const val KEY_AI_PROVIDER = "ai_provider"
        private const val KEY_AI_ENDPOINT = "ai_endpoint"
        private const val KEY_AI_API_KEY = "ai_api_key"
        private const val KEY_AI_MODEL = "ai_model"
        private const val KEY_AI_SYSTEM_PROMPT = "ai_system_prompt"
        private const val KEY_AI_TEMPERATURE = "ai_temperature"
        private const val KEY_AI_MAX_CONTEXT = "ai_max_context_turns"
        private const val KEY_ENABLE_AI_MEMORY = "enable_ai_memory"
        private const val KEY_ENABLE_AI_TOOLS = "enable_ai_tools"
        private const val KEY_ENABLE_DEVICE_TOOLS = "enable_device_tools"
        private const val KEY_ENABLE_MEMORY_TOOLS = "enable_memory_tools"
        private const val KEY_ENABLE_AUTOMATION_TOOL = "enable_automation_tool"
        private const val KEY_ENABLE_CALLING_TOOLS = "enable_calling_tools"
        private const val KEY_ENABLE_SMS_CALLLOG_TOOLS = "enable_sms_calllog_tools"
        private const val KEY_ENABLE_LOCATION_WIFI_TOOLS = "enable_location_wifi_tools"
        private const val KEY_ENABLE_CAMERA_TOOLS = "enable_camera_tools"
        private const val KEY_ENABLE_EMAIL_TOOL = "enable_email_tool"
        private const val KEY_IMAP_HOST = "imap_host"
        private const val KEY_IMAP_PORT = "imap_port"
        private const val KEY_IMAP_EMAIL = "imap_email"
        private const val KEY_IMAP_APP_PASSWORD = "imap_app_password"
        private const val KEY_ENABLE_SHELL_TOOL = "enable_shell_tool"
        private const val KEY_ENABLE_CUSTOM_TOOL_GROUPS = "enable_custom_tool_groups"
        private const val KEY_ENABLE_CALL_ANNOUNCER = "enable_call_announcer"
        private const val KEY_SILENCE_RINGTONE_ON_CALL = "silence_ringtone_on_call"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_VOICE_PREF = "voice_preference"
        private const val KEY_SELECTED_TTS_VOICE = "selected_tts_voice"
        private const val KEY_SHERPA_MODEL_ID = "sherpa_tts_model_id"
        private const val KEY_SHERPA_SPEAKER_ID = "sherpa_tts_speaker_id"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_SPEECH_PITCH = "speech_pitch"
        private const val KEY_AUTO_TRANSLITERATE_TTS = "auto_transliterate_hinglish_tts"
        private const val KEY_CONVERSATION_MODE = "conversation_mode"
        private const val KEY_PREFER_BLUETOOTH = "prefer_bluetooth_audio"
        private const val KEY_AUTO_START_BT_CONNECT = "auto_start_bt_connect"
        private const val KEY_AUTO_STOP_BT_DISCONNECT = "auto_stop_bt_disconnect"
        private const val KEY_AUTO_START_BT_ADDR = "auto_start_bt_address"
        private const val KEY_AUTO_START_BT_NAME = "auto_start_bt_name"
        private const val KEY_PREFER_OFFLINE_SPEECH = "prefer_offline_speech"
        private const val KEY_WAKE_TUNING_V2_MIGRATED = "wake_tuning_v2_migrated"
    }
}
