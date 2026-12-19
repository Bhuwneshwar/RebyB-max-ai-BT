package com.rebyb.vokey.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Built-in Camera2 capture for take_photo (rear) and take_selfie (front).
 * Reports clear errors if Android 14/15 blocks camera hardware while screen is locked/off.
 */
object CameraCaptureTools {

    fun hasCameraPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun capturePhoto(context: Context, isSelfie: Boolean): String {
        if (!hasCameraPermission(context)) {
            return JSONObject()
                .put("ok", false)
                .put("error", "CAMERA permission granted nahi hai. Settings mein Camera permission grant karein.")
                .toString()
        }

        val cm = context.applicationContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return JSONObject().put("ok", false).put("error", "CameraManager available nahi hai.").toString()

        val desiredFacing = if (isSelfie) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        val cameraId = runCatching {
            cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == desiredFacing
            }
        }.getOrNull() ?: return JSONObject()
            .put("ok", false)
            .put("error", "${if (isSelfie) "Front" else "Rear"} camera is device par nahi mila.")
            .toString()

        val jpegSize = pickJpegSize(cm, cameraId)
        val thread = HandlerThread("VokeyCameraCapture").apply { start() }
        val handler = Handler(thread.looper)

        val latch = CountDownLatch(1)
        val capturedBytesRef = AtomicReference<ByteArray?>(null)
        val errorRef = AtomicReference<String?>(null)
        val cameraRef = AtomicReference<CameraDevice?>(null)
        val sessionRef = AtomicReference<CameraCaptureSession?>(null)

        val imageReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
        imageReader.setOnImageAvailableListener({ reader ->
            val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            runCatching {
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                capturedBytesRef.compareAndSet(null, bytes)
            }
            runCatching { image.close() }
            latch.countDown()
        }, handler)

        return try {
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraRef.set(camera)
                    runCatching {
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(imageReader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    sessionRef.set(session)
                                    runCatching {
                                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                            addTarget(imageReader.surface)
                                            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                        }
                                        session.capture(req.build(), null, handler)
                                    }.onFailure { ex ->
                                        errorRef.compareAndSet(null, ex.message ?: "Capture trigger failed")
                                        latch.countDown()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    errorRef.compareAndSet(null, "Camera session configure failed")
                                    latch.countDown()
                                }
                            },
                            handler
                        )
                    }.onFailure { ex ->
                        errorRef.compareAndSet(null, ex.message ?: "Create session failed")
                        latch.countDown()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    runCatching { camera.close() }
                    errorRef.compareAndSet(null, "Camera disconnected")
                    latch.countDown()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    runCatching { camera.close() }
                    val msg = when (error) {
                        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED ->
                            "Android security policy ne screen-off/background par camera block kiya hai (ERROR_CAMERA_DISABLED)."
                        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE ->
                            "Camera kisi aur app ke use mein hai."
                        else -> "Camera error code=$error (screen lock par OS camera block kar sakta hai)."
                    }
                    errorRef.compareAndSet(null, msg)
                    latch.countDown()
                }
            }, handler)

            val completed = latch.await(8, TimeUnit.SECONDS)
            val bytes = capturedBytesRef.get()
            if (!completed || bytes == null || bytes.isEmpty()) {
                val err = errorRef.get() ?: "Camera capture timeout (Android 15 screen-off par camera block kar sakta hai)."
                return JSONObject().put("ok", false).put("error", err).toString()
            }

            val prefix = if (isSelfie) "selfie" else "photo"
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "vokey_${prefix}_$stamp.jpg"
            val outDir = File(context.filesDir, "photos").apply { mkdirs() }
            val outFile = File(outDir, fileName).apply { writeBytes(bytes) }
            val galleryUri = saveToPublicPictures(context, bytes, fileName)

            JSONObject()
                .put("ok", true)
                .put("camera", if (isSelfie) "front" else "rear")
                .put("file_name", fileName)
                .put("internal_path", outFile.absolutePath)
                .put("gallery_uri", galleryUri ?: "")
                .put("size_bytes", bytes.size)
                .put("message", "${if (isSelfie) "Selfie" else "Photo"} capture ho gayi ($fileName).")
                .toString()
        } catch (ex: CameraAccessException) {
            JSONObject()
                .put("ok", false)
                .put("error", "Camera blocked/unavailable: ${ex.message ?: "screen off camera restriction"}")
                .toString()
        } catch (ex: SecurityException) {
            JSONObject()
                .put("ok", false)
                .put("error", "Camera permission/background restriction: ${ex.message ?: "security exception"}")
                .toString()
        } catch (ex: Exception) {
            JSONObject()
                .put("ok", false)
                .put("error", "Camera capture error: ${ex.message ?: "unknown error"}")
                .toString()
        } finally {
            runCatching { sessionRef.get()?.close() }
            runCatching { cameraRef.get()?.close() }
            runCatching { imageReader.close() }
            runCatching { thread.quitSafely() }
        }
    }

    private fun pickJpegSize(cm: CameraManager, cameraId: String): Size {
        val fallback = Size(1280, 960)
        return runCatching {
            val map = cm.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            sizes.filter { it.width in 640..1920 && it.height in 480..1440 }
                .maxByOrNull { it.width * it.height }
                ?: sizes.minByOrNull { it.width * it.height }
                ?: fallback
        }.getOrDefault(fallback)
    }

    private fun saveToPublicPictures(context: Context, bytes: ByteArray, fileName: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/RebyB-Vokey")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri.toString()
        }.getOrNull()
    }
}
