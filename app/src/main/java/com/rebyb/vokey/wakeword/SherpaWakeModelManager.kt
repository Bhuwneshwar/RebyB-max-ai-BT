package com.rebyb.vokey.wakeword

import android.content.Context
import com.rebyb.vokey.speech.SherpaTtsCatalog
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

sealed class SherpaWakeDownloadState {
    data object Idle : SherpaWakeDownloadState()
    data class Downloading(val modelId: String, val progressPercent: Int) : SherpaWakeDownloadState()
    data class Extracting(val modelId: String) : SherpaWakeDownloadState()
    data class Error(val modelId: String, val message: String) : SherpaWakeDownloadState()
}

data class SherpaKwsModelFiles(
    val rootDir: File,
    val encoderFile: File,
    val decoderFile: File,
    val joinerFile: File,
    val tokensFile: File
)

/**
 * Pure-Kotlin catalog & validator for Sherpa Neural Keyword Spotter + Neural Speaker Verification models.
 */
object SherpaWakeModelCatalog {
    const val MODEL_KWS_GIGASPEECH = "kws_gigaspeech_v2"
    private const val LEGACY_BROKEN_KWS_DIR = "kws_gigaspeech"
    const val MODEL_SPEAKER_NEMO = "speaker_nemo"

    const val KWS_ARCHIVE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"
    const val SPEAKER_ONNX_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/nemo_en_speakerverification_speakernet.onnx"
    const val SPEAKER_ONNX_NAME = "nemo_en_speakerverification_speakernet.onnx"

    fun resolveKwsFiles(dir: File): SherpaKwsModelFiles? {
        if (!dir.isDirectory) return null
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        val tokens = files.firstOrNull { it.name == "tokens.txt" } ?: return null
        // Prefer int8 quantized encoder/joiner when present for lower latency/battery
        val encoder = files.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
            ?: return null
        val decoder = files.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
            ?: return null
        val joiner = files.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".int8.onnx") }
            ?: files.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
            ?: return null
        return SherpaKwsModelFiles(dir, encoder, decoder, joiner, tokens)
    }

    fun isValidSpeakerModelFile(file: File, requireOnnxExtension: Boolean = true): Boolean {
        if (!file.isFile || file.length() <= 2_000_000L) return false
        if (requireOnnxExtension && !file.name.endsWith(".onnx")) return false
        return true
    }
}

/**
 * Downloads, validates, and manages optional offline Sherpa Neural KWS (~15 MB)
 * and Speaker Verification (~22 MB) models in private app storage.
 */
class SherpaWakeModelManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rootDir = File(appContext.filesDir, "models/wake_neural")

    private val _downloadState = MutableStateFlow<SherpaWakeDownloadState>(SherpaWakeDownloadState.Idle)
    val downloadState: StateFlow<SherpaWakeDownloadState> = _downloadState.asStateFlow()

    private val _isKwsReady = MutableStateFlow(false)
    val isKwsReady: StateFlow<Boolean> = _isKwsReady.asStateFlow()

    private val _isSpeakerModelReady = MutableStateFlow(false)
    val isSpeakerModelReady: StateFlow<Boolean> = _isSpeakerModelReady.asStateFlow()

    init {
        refreshStatus()
    }

    fun refreshStatus() {
        // Purge broken legacy -mobile KWS archive if present from an earlier install
        val legacyDir = File(rootDir, "kws_gigaspeech")
        if (legacyDir.exists()) {
            runCatching { legacyDir.deleteRecursively() }
        }
        _isKwsReady.value = getReadyKwsFiles() != null
        _isSpeakerModelReady.value = getReadySpeakerModelFile() != null
    }

    fun getReadyKwsFiles(): SherpaKwsModelFiles? {
        val base = File(rootDir, SherpaWakeModelCatalog.MODEL_KWS_GIGASPEECH)
        if (!base.exists()) return null
        SherpaWakeModelCatalog.resolveKwsFiles(base)?.let { return it }
        return base.listFiles()?.firstNotNullOfOrNull { child ->
            if (child.isDirectory) SherpaWakeModelCatalog.resolveKwsFiles(child) else null
        }
    }

    fun getReadySpeakerModelFile(): File? {
        val dir = File(rootDir, SherpaWakeModelCatalog.MODEL_SPEAKER_NEMO)
        val file = File(dir, SherpaWakeModelCatalog.SPEAKER_ONNX_NAME)
        return file.takeIf { SherpaWakeModelCatalog.isValidSpeakerModelFile(it) }
    }

    fun downloadKwsModel() {
        val cur = _downloadState.value
        if (cur is SherpaWakeDownloadState.Downloading || cur is SherpaWakeDownloadState.Extracting) return
        val id = SherpaWakeModelCatalog.MODEL_KWS_GIGASPEECH

        scope.launch {
            val tempArchive = File(appContext.cacheDir, "sherpa-kws.tar.bz2")
            val stageDir = File(rootDir, "$id.staging")
            val targetDir = File(rootDir, id)
            try {
                _downloadState.value = SherpaWakeDownloadState.Downloading(id, 0)
                downloadUrl(SherpaWakeModelCatalog.KWS_ARCHIVE_URL, tempArchive) { pct ->
                    _downloadState.value = SherpaWakeDownloadState.Downloading(id, pct)
                }
                _downloadState.value = SherpaWakeDownloadState.Extracting(id)
                stageDir.deleteRecursively()
                stageDir.mkdirs()

                tempArchive.inputStream().use { extractTarBz2Safely(it, stageDir) }
                val resolved = SherpaWakeModelCatalog.resolveKwsFiles(stageDir)
                    ?: stageDir.listFiles()?.firstNotNullOfOrNull {
                        if (it.isDirectory) SherpaWakeModelCatalog.resolveKwsFiles(it) else null
                    }
                    ?: throw IOException("KWS archive mein encoder/decoder/joiner/tokens nahi mile.")

                targetDir.deleteRecursively()
                rootDir.mkdirs()
                if (!resolved.rootDir.renameTo(targetDir)) {
                    resolved.rootDir.copyRecursively(targetDir, overwrite = true)
                }
                stageDir.deleteRecursively()
                refreshStatus()
                _downloadState.value = SherpaWakeDownloadState.Idle
            } catch (ex: Exception) {
                stageDir.deleteRecursively()
                _downloadState.value = SherpaWakeDownloadState.Error(
                    modelId = id,
                    message = "KWS download failed: ${ex.message ?: "unknown error"}"
                )
            } finally {
                tempArchive.delete()
            }
        }
    }

    fun downloadSpeakerModel() {
        val cur = _downloadState.value
        if (cur is SherpaWakeDownloadState.Downloading || cur is SherpaWakeDownloadState.Extracting) return
        val id = SherpaWakeModelCatalog.MODEL_SPEAKER_NEMO

        scope.launch {
            val tempFile = File(appContext.cacheDir, "sherpa-speaker.tmp.onnx")
            val targetDir = File(rootDir, id)
            val targetFile = File(targetDir, SherpaWakeModelCatalog.SPEAKER_ONNX_NAME)
            try {
                _downloadState.value = SherpaWakeDownloadState.Downloading(id, 0)
                downloadUrl(SherpaWakeModelCatalog.SPEAKER_ONNX_URL, tempFile) { pct ->
                    _downloadState.value = SherpaWakeDownloadState.Downloading(id, pct)
                }
                if (!SherpaWakeModelCatalog.isValidSpeakerModelFile(tempFile, requireOnnxExtension = false)) {
                    throw IOException("Downloaded speaker model invalid ya incomplete hai.")
                }
                targetDir.mkdirs()
                targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                }
                refreshStatus()
                _downloadState.value = SherpaWakeDownloadState.Idle
            } catch (ex: Exception) {
                _downloadState.value = SherpaWakeDownloadState.Error(
                    modelId = id,
                    message = "Voice Match model download failed: ${ex.message ?: "unknown error"}"
                )
            } finally {
                tempFile.delete()
            }
        }
    }

    fun deleteKwsModel() {
        scope.launch {
            File(rootDir, SherpaWakeModelCatalog.MODEL_KWS_GIGASPEECH).deleteRecursively()
            refreshStatus()
            if (_downloadState.value is SherpaWakeDownloadState.Error) {
                _downloadState.value = SherpaWakeDownloadState.Idle
            }
        }
    }

    fun deleteSpeakerModel() {
        scope.launch {
            File(rootDir, SherpaWakeModelCatalog.MODEL_SPEAKER_NEMO).deleteRecursively()
            refreshStatus()
            if (_downloadState.value is SherpaWakeDownloadState.Error) {
                _downloadState.value = SherpaWakeDownloadState.Idle
            }
        }
    }

    private fun downloadUrl(rawUrl: String, destination: File, onProgress: (Int) -> Unit) {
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
                    throw IOException("HTTP $code while downloading wake model")
                }

                val total = conn.contentLengthLong
                destination.parentFile?.mkdirs()
                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var done = 0L
                        var lastPct = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (total > 0L) {
                                val pct = ((done * 100L) / total).toInt().coerceIn(0, 100)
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
                                    val buf = ByteArray(16 * 1024)
                                    while (true) {
                                        val read = tar.read(buf)
                                        if (read <= 0) break
                                        fos.write(buf, 0, read)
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
