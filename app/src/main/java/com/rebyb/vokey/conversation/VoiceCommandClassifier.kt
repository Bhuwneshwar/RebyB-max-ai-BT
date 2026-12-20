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
 * Spoken decision parsed when RebyB Vokey announces an incoming call.
 */
enum class CallVoiceDecision {
    ANSWER,
    REJECT,
    AI_QUERY
}

/**
 * Classifies spoken phrases for ending continuous conversation, stopping the service,
 * and handling incoming-call answer/reject prompts.
 */
object VoiceCommandClassifier {

    /**
     * Detects whether recognized user speech requests stopping listening or
     * returning to wake-word standby.
     */
    fun classifyControlAction(recognizedText: String): VoiceControlAction {
        val normalized = normalizeSpeech(recognizedText)
        if (normalized.isEmpty()) return VoiceControlAction.NONE

        if (normalized == "stop listening" ||
            normalized.contains("stop listening") ||
            normalized == "band karo" ||
            normalized == "listening band karo"
        ) {
            return VoiceControlAction.STOP_SERVICE
        }

        val standbyPhrases = listOf(
            "max sleep",
            "hello max sleep",
            "bye max",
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

    /**
     * Classifies a spoken response to "Call uthana hai ya kaat dein?".
     * Negative/reject phrases are evaluated before affirmative phrases so
     * "mat uthao" or "nahi uthana" never triggers ANSWER.
     */
    fun classifyCallDecision(recognizedText: String): CallVoiceDecision {
        val normalized = normalizeSpeech(recognizedText)
        if (normalized.isEmpty()) return CallVoiceDecision.AI_QUERY

        val rejectPhrases = listOf(
            "mat uthao",
            "nahi uthana",
            "mat uthana",
            "kaat",
            "kat",
            "cut",
            "reject",
            "decline",
            "ignore",
            "cancel",
            "nahi",
            "no",
            "band karo",
            "disconnect",
            "मत उठाओ",
            "नहीं उठाना",
            "काट दो",
            "काट",
            "नहीं",
            "बंद करो"
        )
        if (rejectPhrases.any { phrase ->
                normalized == phrase ||
                    normalized.startsWith("$phrase ") ||
                    normalized.endsWith(" $phrase") ||
                    normalized.contains(" $phrase ")
            }
        ) {
            return CallVoiceDecision.REJECT
        }

        val answerPhrases = listOf(
            "uthao",
            "utha",
            "uthana",
            "answer",
            "accept",
            "pick up",
            "pickup",
            "receive",
            "haan",
            "han",
            "ha",
            "yes",
            "ok",
            "okay",
            "karo",
            "kar do",
            "उठाओ",
            "उठा लो",
            "उठा",
            "हाँ",
            "हां",
            "कर दो"
        )
        if (answerPhrases.any { phrase ->
                normalized == phrase ||
                    normalized.startsWith("$phrase ") ||
                    normalized.endsWith(" $phrase") ||
                    normalized.contains(" $phrase ")
            }
        ) {
            return CallVoiceDecision.ANSWER
        }

        return CallVoiceDecision.AI_QUERY
    }

    private fun normalizeSpeech(raw: String): String {
        return raw
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\u0900-\\u097F ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
