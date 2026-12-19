package com.rebyb.vokey.speech

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

enum class SherpaModelArchitecture {
    VITS_PIPER,
    KOKORO
}

data class SherpaSpeakerOption(
    val id: Int,
    val label: String
)

data class SherpaTtsModelSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val sizeLabel: String,
    val architecture: SherpaModelArchitecture,
    val archiveUrl: String,
    val onnxFileName: String,
    val defaultSpeakerId: Int,
    val speakers: List<SherpaSpeakerOption>
)

sealed class SherpaDownloadState {
    data object Idle : SherpaDownloadState()
    data class Downloading(val modelId: String, val progressPercent: Int) : SherpaDownloadState()
    data class Extracting(val modelId: String) : SherpaDownloadState()
    data class Error(val modelId: String, val message: String) : SherpaDownloadState()
}

/**
 * Pure-Kotlin catalog and path validator for offline open-source sherpa-onnx TTS models.
 */
object SherpaTtsCatalog {
    const val MODEL_PRIYAMVADA = "priyamvada"
    const val MODEL_KOKORO_INT8 = "kokoro_int8"

    val MODELS: List<SherpaTtsModelSpec> = listOf(
        SherpaTtsModelSpec(
            id = MODEL_PRIYAMVADA,
            title = "Piper Priyamvada (Hindi Female)",
            subtitle = "Lightweight & fast offline Hindi VITS neural voice (~64 MB)",
            sizeLabel = "~64 MB",
            architecture = SherpaModelArchitecture.VITS_PIPER,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-hi_IN-priyamvada-medium.tar.bz2",
            onnxFileName = "hi_IN-priyamvada-medium.onnx",
            defaultSpeakerId = 0,
            speakers = listOf(
                SherpaSpeakerOption(0, "Priyamvada (Hindi Female)")
            )
        ),
        SherpaTtsModelSpec(
            id = MODEL_KOKORO_INT8,
            title = "Kokoro-82M Int8 (Hindi + English)",
            subtitle = "Sweet natural neural voices: hf_alpha / hf_beta (Hindi), af_heart / af_bella (English)",
            sizeLabel = "~126 MB",
            architecture = SherpaModelArchitecture.KOKORO,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2",
            onnxFileName = "model.int8.onnx",
            defaultSpeakerId = 31,
            speakers = listOf(
                SherpaSpeakerOption(31, "hf_alpha (Hindi Female)"),
                SherpaSpeakerOption(32, "hf_beta (Hindi Female)"),
                SherpaSpeakerOption(3, "af_heart (English Female • Sweet)"),
                SherpaSpeakerOption(2, "af_bella (English Female • Warm)"),
                SherpaSpeakerOption(7, "af_nova (English Female)"),
                SherpaSpeakerOption(21, "bf_emma (British Female)"),
                SherpaSpeakerOption(33, "hm_omega (Hindi Male)"),
                SherpaSpeakerOption(11, "am_adam (English Male)")
            )
        )
    )

    fun specById(id: String): SherpaTtsModelSpec =
        MODELS.firstOrNull { it.id == id } ?: MODELS.first()

    /**
     * Validates tar entry target paths against Tar-Slip / path-traversal attacks.
     */
    fun isSafeArchiveEntryPath(destRoot: File, entryName: String): Boolean {
        val cleaned = entryName.trim()
        if (cleaned.isEmpty() || cleaned.startsWith("/") || cleaned.startsWith("\\")) {
            return false
        }
        val canonicalRoot = runCatching { destRoot.canonicalFile }.getOrNull() ?: return false
        val target = runCatching { File(canonicalRoot, cleaned).canonicalFile }.getOrNull() ?: return false
        return target.path == canonicalRoot.path ||
            target.path.startsWith(canonicalRoot.path + File.separator)
    }

    fun isValidExtractedModelDir(dir: File, spec: SherpaTtsModelSpec): Boolean {
        if (!dir.isDirectory) return false
        val tokensOk = File(dir, "tokens.txt").isFile
        if (!tokensOk) return false
        return when (spec.architecture) {
            SherpaModelArchitecture.VITS_PIPER -> {
                File(dir, spec.onnxFileName).isFile ||
                    (dir.listFiles()?.any { it.isFile && it.name.endsWith(".onnx") } == true)
            }
            SherpaModelArchitecture.KOKORO -> {
                val hasOnnx = File(dir, spec.onnxFileName).isFile ||
                    File(dir, "model.onnx").isFile
                hasOnnx && File(dir, "voices.bin").isFile
            }
        }
    }
}

/**
 * Manages on-demand downloading, Tar-BZip2 extraction, validation, and deletion
 * of offline open-source sherpa-onnx TTS models in internal storage.
 */
class SherpaTtsModelManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ttsModelsRoot = File(appContext.filesDir, "models/tts")

    private val _downloadState = MutableStateFlow<SherpaDownloadState>(SherpaDownloadState.Idle)
    val downloadState: StateFlow<SherpaDownloadState> = _downloadState.asStateFlow()

    private val _installedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val installedModelIds: StateFlow<Set<String>> = _installedModelIds.asStateFlow()

    init {
        refreshInstalledModels()
    }

    fun refreshInstalledModels() {
        val ready = SherpaTtsCatalog.MODELS.mapNotNull { spec ->
            if (findReadyModelDir(spec.id) != null) spec.id else null
        }.toSet()
        _installedModelIds.value = ready
    }

    fun findReadyModelDir(preferredModelId: String): Pair<SherpaTtsModelSpec, File>? {
        val ordered = buildList {
            add(SherpaTtsCatalog.specById(preferredModelId))
            SherpaTtsCatalog.MODELS.forEach { if (it.id != preferredModelId) add(it) }
        }
        for (spec in ordered) {
            val baseDir = File(ttsModelsRoot, spec.id)
            val validDir = locateModelDir(baseDir, spec)
            if (validDir != null) return spec to validDir
        }
        return null
    }

    fun findSpecificModelDir(modelId: String): File? {
        val spec = SherpaTtsCatalog.specById(modelId)
        return locateModelDir(File(ttsModelsRoot, spec.id), spec)
    }

    fun downloadModel(modelId: String) {
        val current = _downloadState.value
        if (current is SherpaDownloadState.Downloading || current is SherpaDownloadState.Extracting) {
            return
        }
        val spec = SherpaTtsCatalog.specById(modelId)

        scope.launch {
            val tempArchive = File(appContext.cacheDir, "sherpa-${spec.id}.tar.bz2")
            val stageDir = File(ttsModelsRoot, "${spec.id}.staging")
            val targetDir = File(ttsModelsRoot, spec.id)
            try {
                _downloadState.value = SherpaDownloadState.Downloading(spec.id, 0)
                downloadFile(spec.archiveUrl, tempArchive) { pct ->
                    _downloadState.value = SherpaDownloadState.Downloading(spec.id, pct)
                }

                _downloadState.value = SherpaDownloadState.Extracting(spec.id)
                stageDir.deleteRecursively()
                stageDir.mkdirs()

                tempArchive.inputStream().use { raw ->
                    extractTarBz2Safely(raw, stageDir)
                }

                val validInStage = locateModelDir(stageDir, spec)
                    ?: throw IOException("Extracted archive mein ${spec.onnxFileName} / tokens.txt nahi mila.")

                targetDir.deleteRecursively()
                ttsModelsRoot.mkdirs()
                if (!validInStage.renameTo(targetDir)) {
                    validInStage.copyRecursively(targetDir, overwrite = true)
                }
                stageDir.deleteRecursively()

                refreshInstalledModels()
                _downloadState.value = SherpaDownloadState.Idle
            } catch (ex: Exception) {
                stageDir.deleteRecursively()
                _downloadState.value = SherpaDownloadState.Error(
                    modelId = spec.id,
                    message = "Download/extract failed: ${ex.message ?: "unknown error"}"
                )
            } finally {
                tempArchive.delete()
            }
        }
    }

    fun deleteModel(modelId: String) {
        scope.launch {
            File(ttsModelsRoot, modelId).deleteRecursively()
            refreshInstalledModels()
            if (_downloadState.value is SherpaDownloadState.Error) {
                _downloadState.value = SherpaDownloadState.Idle
            }
        }
    }

    private fun locateModelDir(root: File, spec: SherpaTtsModelSpec): File? {
        if (!root.exists()) return null
        if (SherpaTtsCatalog.isValidExtractedModelDir(root, spec)) return root
        return root.listFiles()?.firstOrNull { child ->
            child.isDirectory && SherpaTtsCatalog.isValidExtractedModelDir(child, spec)
        }
    }

    private fun downloadFile(
        rawUrl: String,
        destination: File,
        onProgress: (Int) -> Unit
    ) {
        var currentUrl = rawUrl
        var redirects = 0
        var conn: HttpURLConnection? = null

        try {
            while (true) {
                val url = URL(currentUrl)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 45_000
                    setRequestProperty("User-Agent", "RebyB-Vokey/1.0 (Android)")
                }
                val code = conn.responseCode
                if (code in 300..399 && redirects < 6) {
                    val next = conn.getHeaderField("Location") ?: break
                    currentUrl = URL(url, next).toString()
                    conn.disconnect()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw IOException("HTTP $code while downloading voice model")
                }

                val totalBytes = conn.contentLengthLong
                destination.parentFile?.mkdirs()
                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastPct = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
                break
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractTarBz2Safely(rawStream: InputStream, destRoot: File) {
        val canonicalRoot = destRoot.canonicalFile
        BufferedInputStream(rawStream).use { buffered ->
            BZip2CompressorInputStream(buffered).use { bz2 ->
                TarArchiveInputStream(bz2).use { tar ->
                    var entry = tar.nextEntry
                    while (entry != null) {
                        val name = entry.name.orEmpty()
                        if (name.isNotBlank()) {
                            if (!SherpaTtsCatalog.isSafeArchiveEntryPath(canonicalRoot, name)) {
                                throw IOException("Unsafe archive path blocked: $name")
                            }
                            val outFile = File(canonicalRoot, name).canonicalFile
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else if (!entry.isSymbolicLink && !entry.isLink) {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    val buffer = ByteArray(16 * 1024)
                                    while (true) {
                                        val read = tar.read(buffer)
                                        if (read <= 0) break
                                        fos.write(buffer, 0, read)
                                    }
                                    fos.flush()
                                }
                            }
                        }
                        entry = tar.nextEntry
                    }
                }
            }
        }
    }
}
