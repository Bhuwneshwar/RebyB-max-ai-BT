package com.rebyb.vokey.wakeword

import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingManager
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

data class VoiceVerificationResult(
    val accepted: Boolean,
    val score: Float,
    val method: String,
    val reason: String? = null
)

/**
 * Neural Speaker Verification ("Hey Google" Voice Match) powered by Sherpa-ONNX
 * SpeakerEmbeddingExtractor + Boss's enrolled PCM recordings.
 */
class SherpaSpeakerVerifier(
    private val wakeModelManager: SherpaWakeModelManager,
    private val enrollmentManager: VoiceEnrollmentManager
) {

    private var extractor: SpeakerEmbeddingExtractor? = null
    private var manager: SpeakerEmbeddingManager? = null
    private var loadedModelPath: String? = null
    private var loadedSignature: Long = -1L
    private var bossMeanEmbedding: FloatArray? = null

    @Synchronized
    fun isReadyAndEnrolled(): Boolean {
        return ensureReadyLocked()
    }

    @Synchronized
    fun invalidateEnrollmentCache() {
        loadedSignature = -1L
        bossMeanEmbedding = null
    }

    @Synchronized
    fun verifyCandidatePcm(pcm16: ShortArray, threshold: Float): VoiceVerificationResult? {
        if (!ensureReadyLocked()) return null
        val ext = extractor ?: return null
        val mgr = manager ?: return null
        if (pcm16.size < 3200) {
            return VoiceVerificationResult(
                accepted = false,
                score = 0f,
                method = "Neural Speaker ID",
                reason = "Sample too short (${pcm16.size} samples) for Neural Voice Match"
            )
        }

        val floatSamples = VoiceprintMath.pcm16ToFloats(pcm16)
        val embedding = computeEmbedding(ext, floatSamples) ?: return null
        val meanRef = bossMeanEmbedding
        val score = if (meanRef != null) cosineSimilarity(meanRef, embedding) else 0f
        val verified = runCatching { mgr.verify(BOSS_NAME, embedding, threshold) }.getOrDefault(false) ||
            score >= threshold

        return VoiceVerificationResult(
            accepted = verified,
            score = score,
            method = "Neural Voice Match",
            reason = if (verified) {
                null
            } else {
                "Voice rejected (${String.format(Locale.US, "%.2f", score)} < need ${String.format(Locale.US, "%.2f", threshold)})"
            }
        )
    }

    @Synchronized
    fun release() {
        runCatching { manager?.release() }
        runCatching { extractor?.release() }
        manager = null
        extractor = null
        loadedModelPath = null
        loadedSignature = -1L
        bossMeanEmbedding = null
    }

    private fun ensureReadyLocked(): Boolean {
        val modelFile = wakeModelManager.getReadySpeakerModelFile() ?: return false
        val pcmFiles = enrollmentManager.loadEnrolledPcmFiles()
        if (pcmFiles.isEmpty()) return false

        val signature = pcmFiles.fold(0L) { acc, f -> acc * 31L + f.lastModified() + f.length() }
        if (extractor != null &&
            manager != null &&
            loadedModelPath == modelFile.absolutePath &&
            loadedSignature == signature &&
            bossMeanEmbedding != null
        ) {
            return true
        }

        return try {
            if (extractor == null || loadedModelPath != modelFile.absolutePath) {
                runCatching { extractor?.release() }
                extractor = SpeakerEmbeddingExtractor(
                    assetManager = null,
                    config = SpeakerEmbeddingExtractorConfig(
                        model = modelFile.absolutePath,
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    )
                )
                loadedModelPath = modelFile.absolutePath
            }

            val ext = extractor ?: return false
            val dim = ext.dim()
            runCatching { manager?.release() }
            val newMgr = SpeakerEmbeddingManager(dim)

            val embeddings = pcmFiles.mapNotNull { file ->
                val floats = enrollmentManager.readPcm16AsFloats(file)
                if (floats.isNotEmpty()) computeEmbedding(ext, floats) else null
            }
            if (embeddings.isEmpty()) {
                newMgr.release()
                return false
            }

            newMgr.add(BOSS_NAME, embeddings.toTypedArray())
            manager = newMgr
            bossMeanEmbedding = averageAndNormalize(embeddings, dim)
            loadedSignature = signature
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun computeEmbedding(ext: SpeakerEmbeddingExtractor, samples: FloatArray): FloatArray? {
        val stream = ext.createStream()
        return try {
            stream.acceptWaveform(samples, 16_000)
            stream.inputFinished()
            if (!ext.isReady(stream)) return null
            ext.compute(stream)
        } finally {
            stream.release()
        }
    }

    private fun averageAndNormalize(list: List<FloatArray>, dim: Int): FloatArray {
        val sum = FloatArray(dim)
        list.forEach { vec ->
            for (i in 0 until minOf(dim, vec.size)) {
                sum[i] += vec[i]
            }
        }
        val norm = sqrt(sum.fold(0.0) { acc, v -> acc + v * v }).toFloat().coerceAtLeast(1e-8f)
        for (i in sum.indices) sum[i] /= norm
        return sum
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0.0
        var nA = 0.0
        var nB = 0.0
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            nA += av * av
            nB += bv * bv
        }
        return if (nA > 1e-9 && nB > 1e-9) {
            (dot / (sqrt(nA) * sqrt(nB))).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    companion object {
        private const val BOSS_NAME = "boss"
    }
}
