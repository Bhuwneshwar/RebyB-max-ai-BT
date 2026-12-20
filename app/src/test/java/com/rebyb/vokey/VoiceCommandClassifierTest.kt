package com.rebyb.vokey

import com.rebyb.vokey.conversation.CallVoiceDecision
import com.rebyb.vokey.conversation.VoiceCommandClassifier
import com.rebyb.vokey.conversation.VoiceControlAction
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandClassifierTest {

    @Test
    fun stopListeningPhrasesReturnStopService() {
        assertEquals(
            VoiceControlAction.STOP_SERVICE,
            VoiceCommandClassifier.classifyControlAction("Stop listening")
        )
        assertEquals(
            VoiceControlAction.STOP_SERVICE,
            VoiceCommandClassifier.classifyControlAction("please stop listening now")
        )
        assertEquals(
            VoiceControlAction.STOP_SERVICE,
            VoiceCommandClassifier.classifyControlAction("listening band karo")
        )
    }

    @Test
    fun sleepAndGoodbyePhrasesReturnSleepToStandby() {
        assertEquals(
            VoiceControlAction.SLEEP_TO_STANDBY,
            VoiceCommandClassifier.classifyControlAction("Max sleep")
        )
        assertEquals(
            VoiceControlAction.SLEEP_TO_STANDBY,
            VoiceCommandClassifier.classifyControlAction("Hello Max sleep")
        )
        assertEquals(
            VoiceControlAction.SLEEP_TO_STANDBY,
            VoiceCommandClassifier.classifyControlAction("Vokey sleep")
        )
        assertEquals(
            VoiceControlAction.SLEEP_TO_STANDBY,
            VoiceCommandClassifier.classifyControlAction("Goodbye!")
        )
        assertEquals(
            VoiceControlAction.SLEEP_TO_STANDBY,
            VoiceCommandClassifier.classifyControlAction("ok goodbye")
        )
    }

    @Test
    fun normalQuestionsReturnNone() {
        assertEquals(
            VoiceControlAction.NONE,
            VoiceCommandClassifier.classifyControlAction("Aaj mausam kaisa hai")
        )
        assertEquals(
            VoiceControlAction.NONE,
            VoiceCommandClassifier.classifyControlAction("Tell me a joke")
        )
        assertEquals(
            VoiceControlAction.NONE,
            VoiceCommandClassifier.classifyControlAction("   ")
        )
    }

    @Test
    fun incomingCallDecisionClassifiesAnswerRejectAndFollowUpAiQueries() {
        assertEquals(
            CallVoiceDecision.ANSWER,
            VoiceCommandClassifier.classifyCallDecision("Uthao")
        )
        assertEquals(
            CallVoiceDecision.ANSWER,
            VoiceCommandClassifier.classifyCallDecision("हाँ कॉल उठा लो")
        )
        assertEquals(
            CallVoiceDecision.REJECT,
            VoiceCommandClassifier.classifyCallDecision("Mat uthao")
        )
        assertEquals(
            CallVoiceDecision.REJECT,
            VoiceCommandClassifier.classifyCallDecision("काट दो")
        )
        assertEquals(
            CallVoiceDecision.AI_QUERY,
            VoiceCommandClassifier.classifyCallDecision("Aaj ka weather batao")
        )
    }
}
