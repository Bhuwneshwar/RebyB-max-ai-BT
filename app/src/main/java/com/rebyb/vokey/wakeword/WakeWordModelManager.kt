package com.rebyb.vokey.wakeword

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Installation state of the local offline Vosk wake-word model.
 */
sealed class WakeWordModelState {
    data object NotInstalled : WakeWordModelState()
    data class Downloading(val progressPercent: Int) : WakeWordModelState()
    data object Extracting : WakeWordModelState()
    data class Ready(val modelDir: File) : WakeWordModelState()
    data class Error(val message: String) : WakeWordModelState()
}

/**
 * Manages downloading, importing, validating, and deleting the local offline
 * Vosk model used for wake-word detection without streaming audio to servers.
 */
class WakeWordModelManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val modelsRoot = File(appContext.filesDir, "models")
    private val wakeWordDir = File(modelsRoot, "wakeword")

    private val _state = MutableStateFlow<WakeWordModelState>(WakeWordModelState.NotInstalled)
    val state: StateFlow<WakeWordModelState> = _state.asStateFlow()

    init {
        refreshState()
    }

    /**
     * Checks whether a valid offline Vosk wake-word model is present on internal storage.
     */
    fun refreshState() {
        val modelDir = findValidModelDir(wakeWordDir)
        _state.value = if (modelDir != null) {
            WakeWordModelState.Ready(modelDir)
        } else {
            WakeWordModelState.NotInstalled
        }
    }

    /**
     * Returns the installed model directory if ready, or null otherwise.
     */
    fun getReadyModelDir(): File? {
        val current = _state.value
        if (current is WakeWordModelState.Ready && isValidVoskModelDir(current.modelDir)) {
            return current.modelDir
        }
        return findValidModelDir(wakeWordDir)
    }

    /**
     * Downloads and extracts the compact English-India Vosk model (~36 MB) for offline wake-word spotting.
     */
    fun downloadDefaultModel() {
        if (_state.value is WakeWordModelState.Downloading || _state.value is WakeWordModelState.Extracting) {
            return
        }
        scope.launch {
            val tempZip = File(appContext.cacheDir, "vosk-wakeword-temp.zip")
            try {
                _state.value = WakeWordModelState.Downloading(0)
                downloadFile(MODEL_URL, tempZip) { pct ->
                    _state.value = WakeWordModelState.Downloading(pct)
                }
                _state.value = WakeWordModelState.Extracting
                tempZip.inputStream().use { input ->
                    extractZipSafely(input, wakeWordDir)
                }
                val validDir = findValidModelDir(wakeWordDir)
                    ?: throw IOException("Downloaded archive mein valid Vosk model files nahi mile.")
                _state.value = WakeWordModelState.Ready(validDir)
            } catch (ex: Exception) {
                _state.value = WakeWordModelState.Error(
                    "Model download/extract fail hua: ${ex.message ?: "unknown error"}"
                )
            } finally {
                tempZip.delete()
            }
        }
    }

    /**
     * Imports a user-supplied Vosk model ZIP archive via Android's document picker.
     */
    fun importModelFromZipUri(uri: Uri) {
        if (_state.value is WakeWordModelState.Downloading || _state.value is WakeWordModelState.Extracting) {
            return
        }
        scope.launch {
            try {
                _state.value = WakeWordModelState.Extracting
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw IOException("Selected ZIP file open nahi ho payi.")
                input.use { stream ->
                    extractZipSafely(stream, wakeWordDir)
                }
                val validDir = findValidModelDir(wakeWordDir)
                    ?: throw IOException("Selected ZIP valid Vosk model nahi hai (am/final.mdl missing).")
                _state.value = WakeWordModelState.Ready(validDir)
            } catch (ex: Exception) {
                _state.value = WakeWordModelState.Error(
                    "ZIP import fail hua: ${ex.message ?: "unknown error"}"
                )
            }
        }
    }

    /**
     * Removes the downloaded wake-word model from internal app storage.
     */
    fun deleteModel() {
        scope.launch {
            wakeWordDir.deleteRecursively()
            _state.value = WakeWordModelState.NotInstalled
        }
    }

    private fun downloadFile(urlString: String, target: File, onProgress: (Int) -> Unit) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(urlString)
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }

            val totalBytes = connection.contentLengthLong
            var downloaded = 0L
            var lastReportedPct = -1

            target.parentFile?.mkdirs()
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractZipSafely(inputStream: InputStream, destinationDir: File) {
        if (destinationDir.exists()) {
            destinationDir.deleteRecursively()
        }
        destinationDir.mkdirs()

        val canonicalDest = destinationDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(inputStream)).use { zip ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                val outFile = File(destinationDir, entry.name)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalDest) && canonicalOut != destinationDir.canonicalPath) {
                    throw SecurityException("Unsafe zip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        while (true) {
                            val count = zip.read(buffer)
                            if (count == -1) break
                            out.write(buffer, 0, count)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private fun findValidModelDir(root: File): File? {
        if (!root.exists() || !root.isDirectory) return null
        if (isValidVoskModelDir(root)) return root
        return root.listFiles()
            ?.firstOrNull { it.isDirectory && isValidVoskModelDir(it) }
    }

    private fun isValidVoskModelDir(dir: File): Boolean {
        val amModel = File(dir, "am/final.mdl")
        val confFile = File(dir, "conf/mfcc.conf")
        return amModel.isFile && confFile.isFile
    }

    companion object {
        const val MODEL_NAME = "vosk-model-small-en-in-0.4"
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
    }
}
