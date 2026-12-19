package com.rebyb.vokey

import android.speech.tts.Voice
import com.rebyb.vokey.ai.PersonaPresets
import com.rebyb.vokey.ai.PersonaProfile
import com.rebyb.vokey.ai.PersonaStoreCodec
import com.rebyb.vokey.speech.MarkdownSpeechFormatter
import com.rebyb.vokey.speech.SherpaTtsCatalog
import com.rebyb.vokey.speech.TtsVoiceRanker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PersonasAndVoiceTest {

    @Test
    fun `persona codec roundtrip preserves custom personas and merges presets`() {
        val custom = PersonaProfile(
            id = "custom_dost",
            name = "Pyari Dost",
            shortLabel = "Dost",
            tagline = "Best friend vibe",
            systemPrompt = "Talk like a supportive best friend.",
            wakeGreeting = "Hey dost, boliye kya plan hai?",
            speechPitch = 1.15f,
            speechRate = 0.95f,
            isBuiltIn = false
        )
        val encoded = PersonaStoreCodec.encodeProfiles(PersonaPresets.DEFAULTS + custom)
        val decoded = PersonaStoreCodec.decodeProfiles(encoded)
        val merged = PersonaStoreCodec.mergeWithDefaults(decoded)

        assertEquals(PersonaPresets.DEFAULTS.size + 1, merged.size)
        val loadedCustom = merged.firstOrNull { it.id == "custom_dost" }
        assertNotNull(loadedCustom)
        assertEquals("Pyari Dost", loadedCustom?.name)
        assertEquals(1.15f, loadedCustom?.speechPitch ?: 0f, 0.01f)
        assertFalse(loadedCustom?.isBuiltIn ?: true)
    }

    @Test
    fun `persona matcher resolves built-in keywords and custom names`() {
        val custom = PersonaProfile(
            id = "custom_study",
            name = "Math Coach",
            shortLabel = "Coach",
            tagline = "Math helper",
            systemPrompt = "Solve math clearly.",
            wakeGreeting = "Chalo math solve karein!",
            isBuiltIn = false
        )
        val all = PersonaPresets.DEFAULTS + custom

        assertEquals(
            PersonaPresets.ID_MENTOR,
            PersonaStoreCodec.findBestMatch(all, "Mentor mode on karo")?.id
        )
        assertEquals(
            PersonaPresets.ID_PRODUCTIVITY,
            PersonaStoreCodec.findBestMatch(all, "productivity")?.id
        )
        assertEquals(
            PersonaPresets.ID_JARVIS,
            PersonaStoreCodec.findBestMatch(all, "Switch to JARVIS")?.id
        )
        assertEquals(
            "custom_study",
            PersonaStoreCodec.findBestMatch(all, "math coach")?.id
        )
    }

    @Test
    fun `sweet neural ranker prefers online HD Hindi female when online and local when offline`() {
        val hiaNetScoreOnline = TtsVoiceRanker.scoreVoice(
            voiceName = "hi-in-x-hia-network",
            language = "hi",
            country = "IN",
            features = emptySet(),
            isNetworkRequired = true,
            quality = Voice.QUALITY_HIGH,
            targetLang = "hi",
            preferSweetNeural = true,
            isOnline = true
        )
        val localFemaleOnline = TtsVoiceRanker.scoreVoice(
            voiceName = "hi-in-x-hia-local",
            language = "hi",
            country = "IN",
            features = emptySet(),
            isNetworkRequired = false,
            quality = Voice.QUALITY_HIGH,
            targetLang = "hi",
            preferSweetNeural = true,
            isOnline = true
        )
        val maleScore = TtsVoiceRanker.scoreVoice(
            voiceName = "hi-in-x-hid-network",
            language = "hi",
            country = "IN",
            features = emptySet(),
            isNetworkRequired = true,
            quality = Voice.QUALITY_HIGH,
            targetLang = "hi",
            preferSweetNeural = true,
            isOnline = true
        )
        assertTrue(hiaNetScoreOnline > localFemaleOnline)
        assertTrue(hiaNetScoreOnline > maleScore)

        val localWhenOffline = TtsVoiceRanker.scoreVoice(
            voiceName = "hi-in-x-hia-local",
            language = "hi",
            country = "IN",
            features = emptySet(),
            isNetworkRequired = false,
            quality = Voice.QUALITY_HIGH,
            targetLang = "hi",
            preferSweetNeural = true,
            isOnline = false
        )
        val netWhenOffline = TtsVoiceRanker.scoreVoice(
            voiceName = "hi-in-x-hia-network",
            language = "hi",
            country = "IN",
            features = emptySet(),
            isNetworkRequired = true,
            quality = Voice.QUALITY_HIGH,
            targetLang = "hi",
            preferSweetNeural = true,
            isOnline = false
        )
        assertTrue(localWhenOffline > netWhenOffline)
    }

    @Test
    fun `conversational speech formatter polishes openers and removes markdown`() {
        val spoken = MarkdownSpeechFormatter.toConversationalSpeechText(
            "Haan ji Boss **aaj ka plan** ready hai!\n\n- Subah walk karein"
        )
        assertFalse(spoken.contains("**"))
        assertTrue(spoken.startsWith("Haan ji Boss, "))
        assertTrue(spoken.contains("aaj ka plan"))
        assertTrue(spoken.contains("Subah walk karein"))
    }

    @Test
    fun `sherpa archive path check blocks traversal and allows normal paths`() {
        val root = File("/tmp/tts-test-root")
        assertTrue(SherpaTtsCatalog.isSafeArchiveEntryPath(root, "vits-piper-hi_IN/tokens.txt"))
        assertFalse(SherpaTtsCatalog.isSafeArchiveEntryPath(root, "../../evil.so"))
        assertFalse(SherpaTtsCatalog.isSafeArchiveEntryPath(root, "/etc/passwd"))
    }
}
