package com.rebyb.vokey.ui

/**
 * High-level runtime state of the voice assistant displayed on the main screen.
 */
enum class AssistantStatus(val label: String, val hint: String) {
    SLEEPING("Sleeping", "Tap Start Listening or say the wake word once active"),
    LISTENING("Listening", "Sun rahi hoon, boliye Boss..."),
    THINKING("Thinking", "Aapka sawaal samajh rahi hoon..."),
    SPEAKING("Speaking", "RebyB Vokey bol rahi hai...")
}

/**
 * Conversation flow behavior after wake-word activation.
 */
enum class ConversationMode(val label: String, val description: String) {
    CONTINUOUS(
        label = "Continuous Mode",
        description = "Wake word ke baad lagatar baat karein jab tak aap \"Vokey sleep\", \"Stop listening\", ya \"Goodbye\" na kahein."
    ),
    SINGLE_COMMAND(
        label = "Single Command Mode",
        description = "Ek command sunne aur jawab dene ke baad wapas wake-word listening par laut jayegi."
    )
}

/**
 * Primary recognition and response language preference.
 */
enum class AssistantLanguage(val label: String, val localeTag: String) {
    HINGLISH("Hinglish (Hindi + English)", "hi-IN"),
    HINDI("Hindi", "hi-IN"),
    ENGLISH("English (India)", "en-IN")
}

/**
 * Supported modular AI API provider presets.
 */
enum class AiProviderType(
    val label: String,
    val defaultEndpoint: String,
    val defaultModel: String
) {
    OPENAI_COMPATIBLE(
        label = "OpenAI",
        defaultEndpoint = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini"
    ),
    GEMINI_COMPATIBLE(
        label = "Gemini",
        defaultEndpoint = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-2.5-flash"
    ),
    GROQ(
        label = "Groq",
        defaultEndpoint = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "llama-3.3-70b-versatile"
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultEndpoint = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "openai/gpt-4o-mini"
    ),
    OPENCODE(
        label = "OpenCode",
        defaultEndpoint = "https://opencode.ai/inference/openai/v1/chat/completions",
        defaultModel = "big-pickle"
    ),
    CUSTOM(
        label = "Custom",
        defaultEndpoint = "",
        defaultModel = ""
    )
}

/**
 * Voice profile preference for Text-to-Speech.
 */
enum class VoicePreference(val label: String) {
    SWEET_NEURAL("Android Sweet Neural (HD Online Preferred)"),
    FEMALE_HINDI("Android Female Hindi (Offline Preferred)"),
    OFFLINE_NEURAL("Sherpa-ONNX Offline Neural (Priyamvada / Kokoro)"),
    SYSTEM_DEFAULT("System Default Voice")
}

/**
 * Wake-word detection engine backend.
 */
enum class WakeWordEngine(val label: String) {
    ENHANCED_VOSK("Enhanced Vosk + Acoustic Voiceprint (0 MB Extra)"),
    SHERPA_NEURAL("Sherpa Neural KWS + Boss Voice Match (~15–37 MB)")
}

/**
 * Persistent user settings for RebyB Vokey.
 */
data class AssistantSettings(
    val wakeWord: String = "Max",
    val wakeWordSensitivity: Float = 0.65f,
    val wakeWordEngine: WakeWordEngine = WakeWordEngine.ENHANCED_VOSK,
    val requireEnrolledVoiceMatch: Boolean = true,
    val voiceMatchThreshold: Float = 0.45f,
    val kwsTriggerThreshold: Float = 0.15f,
    val kwsBoostingScore: Float = 2.2f,
    val aiProvider: AiProviderType = AiProviderType.OPENAI_COMPATIBLE,
    val aiEndpoint: String = AiProviderType.OPENAI_COMPATIBLE.defaultEndpoint,
    val aiApiKey: String = "",
    val aiModel: String = AiProviderType.OPENAI_COMPATIBLE.defaultModel,
    val customSystemPrompt: String = "",
    val aiTemperature: Float = 0.7f,
    val maxContextTurns: Int = 14,
    val enableAiMemory: Boolean = true,
    val enableAiTools: Boolean = true,
    val enableDeviceTools: Boolean = true,
    val enableMemoryTools: Boolean = true,
    val enableAutomationTool: Boolean = true,
    val enableCallingTools: Boolean = true,
    val enableSmsAndCallLogTools: Boolean = true,
    val enableLocationAndWifiTools: Boolean = true,
    val enableCameraTools: Boolean = true,
    val enableEmailTool: Boolean = true,
    val imapHost: String = "imap.gmail.com",
    val imapPort: Int = 993,
    val imapEmail: String = "",
    val imapAppPassword: String = "",
    val enableShellTool: Boolean = false,
    val enableCustomToolGroups: Boolean = true,
    val enableCallAnnouncer: Boolean = true,
    val silenceRingtoneOnCallAnnounce: Boolean = true,
    val language: AssistantLanguage = AssistantLanguage.HINGLISH,
    val voicePreference: VoicePreference = VoicePreference.SWEET_NEURAL,
    val selectedTtsVoiceName: String = "",
    val sherpaModelId: String = "priyamvada",
    val sherpaSpeakerId: Int = 31,
    val speechRate: Float = 0.96f,
    val speechPitch: Float = 1.12f,
    val autoTransliterateHinglishForTts: Boolean = true,
    val conversationMode: ConversationMode = ConversationMode.CONTINUOUS,
    val preferBluetoothAudio: Boolean = true,
    val autoStartOnBluetoothConnect: Boolean = false,
    val autoStopOnBluetoothDisconnect: Boolean = false,
    val autoStartBluetoothDeviceAddress: String = "",
    val autoStartBluetoothDeviceName: String = "",
    val preferOfflineSpeech: Boolean = false
)

/**
 * Current Bluetooth headset audio routing status.
 * Separately tracks output (speaker) and input (microphone) availability.
 */
data class BluetoothStatus(
    val isConnected: Boolean = false,
    val deviceName: String? = null,
    val hasBluetoothMic: Boolean = false,
    val hasBluetoothSpeaker: Boolean = false,
    val isCommunicationRouteActive: Boolean = false,
    val profileLabel: String = "None"
) {
    val label: String
        get() = when {
            !isConnected -> "BT: Not Connected"
            hasBluetoothMic && hasBluetoothSpeaker -> {
                val name = deviceName?.takeIf { it.isNotBlank() } ?: "Headset"
                "BT: $name (Mic+Audio)"
            }
            hasBluetoothSpeaker -> {
                val name = deviceName?.takeIf { it.isNotBlank() } ?: "Audio"
                "BT: $name (Audio Only)"
            }
            else -> "BT: Connected ($profileLabel)"
        }
}

/**
 * Current AI provider configuration status.
 */
data class AiConnectionStatus(
    val isConfigured: Boolean,
    val label: String
)

/**
 * Speaker role for conversation history entries.
 */
enum class MessageRole {
    USER,
    ASSISTANT
}

/**
 * Single turn in the conversation history.
 */
data class ConversationMessage(
    val id: String,
    val role: MessageRole,
    val text: String,
    val timestampMillis: Long
)
