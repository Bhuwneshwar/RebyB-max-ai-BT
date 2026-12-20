package com.rebyb.vokey

import com.rebyb.vokey.wakeword.KwsBpeTokenizer
import com.rebyb.vokey.wakeword.VoiceprintMath
import com.rebyb.vokey.wakeword.WakeEnrollmentCodec
import com.rebyb.vokey.wakeword.WakeEnrollmentProfile
import com.rebyb.vokey.wakeword.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WakeWordCombinedTest {

    @Test
    fun `wake phrase matcher keeps multiword strict and filters confusable decoys`() {
        val multi = WakePhraseMatcher.buildWakePhrases("Hey Vokey")
        assertEquals(listOf("hey vokey"), multi)

        val single = WakePhraseMatcher.buildWakePhrases("Max")
        assertEquals(listOf("max", "hey max", "ok max", "hello max"), single)

        val grammar = WakePhraseMatcher.buildGrammarJson(multi)
        assertTrue(grammar.contains("\"hey vokey\""))
        assertTrue(grammar.contains("\"thanks\""))
        assertTrue(grammar.contains("\"[unk]\""))
        // "hey" is part of "hey vokey" so must NOT appear as standalone decoy shadowing it
        assertFalse(grammar.contains(",\"hey\","))
    }

    @Test
    fun `vosk word confidence gate rejects low confidence noise and partial guesses`() {
        val phrases = WakePhraseMatcher.buildWakePhrases("Hey Max")
        val minConf = WakePhraseMatcher.requiredConfidence(0.65f, singleWordWake = false)

        val goodFinal = """{"result":[{"conf":0.91,"word":"hey"},{"conf":0.87,"word":"max"}],"text":"hey max"}"""
        val okEval = WakePhraseMatcher.evaluateWordResult(goodFinal, phrases, minConf, isFinal = true)
        assertTrue(okEval.matched)

        val noisyFinal = """{"result":[{"conf":0.42,"word":"hey"},{"conf":0.51,"word":"max"}],"text":"hey max"}"""
        val badEval = WakePhraseMatcher.evaluateWordResult(noisyFinal, phrases, minConf, isFinal = true)
        assertFalse(badEval.matched)
        assertNotNull(badEval.rejectionReason)

        val noConfPartial = """{"partial":"hey max"}"""
        val partialRejected = WakePhraseMatcher.evaluateWordResult(noConfPartial, phrases, minConf, isFinal = false)
        assertFalse(partialRejected.matched)

        // Substring boundary safety ("hey maximum" != "hey max")
        assertNull(WakePhraseMatcher.matchesPhraseBoundary("hey maximum", phrases))
    }

    @Test
    fun `kws bpe tokenizer encodes custom phrases accurately`() {
        val sampleTokens = """
            <blk> 0
            <sos/eos> 1
            <unk> 2
            S 3
            T 4
            E 10
            Y 17
            M 19
            O 22
            R 24
            A 25
            L 33
            I 36
            ▁ 20
            ▁HE 49
            LL 60
            ▁M 68
            ▁S 31
            RI 58
            X 99
        """.trimIndent()

        val vocab = KwsBpeTokenizer.parseTokensVocab(sampleTokens)
        assertEquals(listOf("▁HE", "Y"), KwsBpeTokenizer.encodeWord("Hey", vocab))
        assertEquals(listOf("▁HE", "LL", "O"), KwsBpeTokenizer.encodeWord("Hello", vocab))

        val encoded = KwsBpeTokenizer.buildEncodedKeywordsString(
            rawWakeWord = "Hey Max",
            vocab = vocab,
            boostingScore = 2.0f,
            triggerThreshold = 0.25f
        )
        assertEquals("▁HE Y ▁M A X :2.00 #0.25 @HEY_MAX", encoded)

        val fileLines = KwsBpeTokenizer.buildEncodedKeywordsFileContent(
            rawWakeWord = "Max",
            vocab = vocab,
            boostingScore = 2.0f,
            triggerThreshold = 0.25f
        ).lines()
        assertEquals(3, fileLines.size)
        assertTrue(fileLines[0].endsWith("@MAX"))
    }

    @Test
    fun `voiceprint math discriminates frequencies and trims silence`() {
        val sampleRate = 16_000
        val speechSamples = ShortArray(sampleRate / 2) { i ->
            val tone = 0.5 * sin(2.0 * PI * 320.0 * i / sampleRate) +
                0.35 * sin(2.0 * PI * 850.0 * i / sampleRate)
            (tone * 20000).toInt().toShort()
        }
        val padded = ShortArray(sampleRate / 2) { 0 } + speechSamples + ShortArray(sampleRate / 2) { 0 }
        val trimmed = VoiceprintMath.trimSpeechSegment(padded, noiseFloorRms = 0.005f)
        assertTrue(trimmed.size < padded.size)
        assertTrue(trimmed.size >= speechSamples.size)

        val vp1 = VoiceprintMath.extractVoiceprint(speechSamples)
        val vpSame = VoiceprintMath.extractVoiceprint(
            ShortArray(sampleRate / 2) { i ->
                val tone = 0.48 * sin(2.0 * PI * 325.0 * i / sampleRate) +
                    0.32 * sin(2.0 * PI * 845.0 * i / sampleRate)
                (tone * 18000).toInt().toShort()
            }
        )
        val vpDifferent = VoiceprintMath.extractVoiceprint(
            ShortArray(sampleRate / 2) { i ->
                val tone = 0.6 * sin(2.0 * PI * 3400.0 * i / sampleRate)
                (tone * 20000).toInt().toShort()
            }
        )

        val simSame = VoiceprintMath.similarityScore(vp1, vpSame)
        val simDiff = VoiceprintMath.similarityScore(vp1, vpDifferent)
        assertTrue("Expected same-voice ($simSame) > different-frequency ($simDiff)", simSame > simDiff + 0.15f)
    }

    @Test
    fun `wake enrollment codec roundtrips profile cleanly`() {
        val speech = ShortArray(6400) { i -> (sin(2.0 * PI * 400.0 * i / 16000.0) * 16000).toInt().toShort() }
        val vp = VoiceprintMath.extractVoiceprint(speech)
        val profile = WakeEnrollmentProfile(
            wakeWord = "Hey Vokey",
            roomNoiseFloorRms = 0.012f,
            averageVoiceprint = vp,
            sampleCount = 3,
            enrolledAtMillis = 123456789L
        )
        val json = WakeEnrollmentCodec.encode(profile)
        val decoded = WakeEnrollmentCodec.decode(json)
        assertNotNull(decoded)
        assertEquals("Hey Vokey", decoded?.wakeWord)
        assertEquals(0.012f, decoded?.roomNoiseFloorRms ?: 0f, 0.001f)
        assertEquals(vp.bandEnergies.size, decoded?.averageVoiceprint?.bandEnergies?.size)
    }

    @Test
    fun `peak frame rms and peak window handle short silence-padded wake words`() {
        val sampleRate = 16_000
        // 300ms speech surrounded by 1.7s silence inside a 2s ring buffer
        val silenceBefore = ShortArray(20_000) { 0 }
        val shortWake = ShortArray(4_800) { i -> (sin(2.0 * PI * 360.0 * i / sampleRate) * 6000).toInt().toShort() }
        val silenceAfter = ShortArray(7_200) { 0 }
        val ringPcm = silenceBefore + shortWake + silenceAfter

        val meanRms = VoiceprintMath.computeRms(ringPcm)
        val peakRms = VoiceprintMath.computePeakFrameRms(ringPcm)
        assertTrue("Expected peakRms ($peakRms) to greatly exceed diluted meanRms ($meanRms)", peakRms > meanRms * 2f)
        assertTrue("Expected peakRms ($peakRms) >= 0.05f", peakRms >= 0.05f)

        val window = VoiceprintMath.extractWindowAroundPeak(ringPcm, targetSamples = 14_400)
        assertEquals(14_400, window.size)
        assertTrue(VoiceprintMath.computePeakFrameRms(window) >= peakRms * 0.9f)
    }
}
