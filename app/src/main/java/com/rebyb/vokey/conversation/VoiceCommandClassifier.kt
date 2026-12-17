package com.rebyb.vokey.conversation

import java.util.Locale

/**
 * Control intent parsed from user speech during an active conversation.
 */
enum class VoiceControlAction {
    NONE,
    SLEEP_TO_STANDBY,
    STOP_SERVICE
}

/**
 * Classifies spoken phrases for ending continuous conversation or stopping the service.
 */
object VoiceCommandClassifier {

    /**
     * Detects whether recognized user speech requests stopping listening or
     * returning to wake-word standby.
     */
    fun classifyControlAction(recognizedText: String): VoiceControlAction {
        val normalized = recognizedText
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (normalized.isEmpty()) return VoiceControlAction.NONE

        if (normalized == "stop listening" ||
            normalized.contains("stop listening") ||
            normalized == "band karo" ||
            normalized == "listening band karo"
        ) {
            return VoiceControlAction.STOP_SERVICE
        }

        val standbyPhrases = listOf(
            "vokey sleep",
            "bokey sleep",
            "ok sleep",
            "go to sleep",
            "goodbye",
            "good bye",
            "bye vokey",
            "bye bye"
        )
        if (standbyPhrases.any { phrase ->
                normalized == phrase ||
                    normalized.startsWith("$phrase ") ||
                    normalized.endsWith(" $phrase")
            }
        ) {
            return VoiceControlAction.SLEEP_TO_STANDBY
        }

        return VoiceControlAction.NONE
    }
}
