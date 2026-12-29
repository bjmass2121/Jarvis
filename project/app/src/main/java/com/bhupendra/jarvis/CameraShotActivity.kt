package com.bhupendra.jarvis

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch

/** Invisible activity: takes one real photo with Camera2 and reports whether it was saved. */
class CameraShotActivity : Activity() {
    companion object {
        @Volatile var latch: CountDownLatch? = null
        @Volatile var result: String = ""
        @Volatile var ok: Boolean = false
    }

    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var jpeg: ImageReader? = null
    private var preview: ImageReader? = null
    private var sensor = 90
    private var front = false
    private var finished = false
    private val thread = HandlerThread("jarvis-camera").also { it.start() }
    private val h = Handler(thread.looper)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        front = intent.getBooleanExtra("front", false)
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 71)
        } else start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) start()
        else end(false, "Camera permission nahi mili. Phone Settings > Apps > Jarvis > Permissions mein Camera allow kijiye.")
    }

    private fun start() {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing }
                ?: return end(false, if (front) "Phone mein front camera nahi mila." else "Phone mein back camera nahi mila.")
            val ch = cm.getCameraCharacteristics(id)
            sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return end(false, "Camera ki settings nahi padh paya.")
            val jSizes = map.getOutputSizes(ImageFormat.JPEG)
            val js = jSizes.filter { it.width.toLong() * it.height <= 8_000_000L }.maxByOrNull { it.width.toLong() * it.height } ?: jSizes.first()
            val pSizes = map.getOutputSizes(ImageFormat.YUV_420_888)
            val ps = pSizes.filter { it.width <= 1280 }.maxByOrNull { it.width.toLong() * it.height } ?: pSizes.first()
            jpeg = ImageReader.newInstance(js.width, js.height, ImageFormat.JPEG, 1)
            preview = ImageReader.newInstance(ps.width, ps.height, ImageFormat.YUV_420_888, 2)
            preview!!.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, h)
            jpeg!!.setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage()
                if (img != null) {
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    img.close()
                    save(bytes)
                }
            }, h)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(c: CameraDevice) { camera = c; createSession() }
                override fun onDisconnected(c: CameraDevice) { c.close(); end(false, "Camera beech mein disconnect ho gaya.") }
                override fun onError(c: CameraDevice, error: Int) { c.close(); end(false, "Camera nahi khula (error $error). Shayad koi aur app camera use kar rahi hai.") }
            }, h)
        } catch (e: SecurityException) {
            end(false, "Camera permission nahi mili.")
        } catch (e: CameraAccessException) {
            end(false, "Camera access error: ${e.message}")
        } catch (e: Exception) {
            end(false, "Camera error: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun createSession() {
        val c = camera ?: return
        try {
            c.createCaptureSession(listOf(preview!!.surface, jpeg!!.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        val rb = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        rb.addTarget(preview!!.surface)
                        rb.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        rb.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        s.setRepeatingRequest(rb.build(), null, h)
                        h.postDelayed({ shoot() }, 1300)
                    } catch (e: Exception) { end(false, "Camera preview shuru nahi hua: ${e.message}") }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { end(false, "Camera session nahi ban paya.") }
            }, h)
        } catch (e: Exception) { end(false, "Camera session error: ${e.message}") }
    }

    private fun shoot() {
        val c = camera ?: return
        val s = session ?: return
        try {
            val rb = c.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            rb.addTarget(jpeg!!.surface)
            rb.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            rb.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            rb.set(CaptureRequest.JPEG_ORIENTATION, sensor)
            rb.set(CaptureRequest.JPEG_QUALITY, 95.toByte())
            s.capture(rb.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {}
                override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: android.hardware.camera2.CaptureFailure) {
                    end(false, "Photo capture fail ho gaya.")
                }
            }, h)
            h.postDelayed({ end(false, "Photo 6 second mein save nahi hui.") }, 6000)
        } catch (e: Exception) { end(false, "Photo capture error: ${e.message}") }
    }

    private fun save(bytes: ByteArray) {
        try {
            val name = "JARVIS_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
            val where: String
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Jarvis")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw java.io.IOException("Gallery entry nahi bani")
                contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                contentResolver.update(uri, done, null, null)
                val size = contentResolver.openInputStream(uri)!!.use { it.readBytes().size }
                if (size != bytes.size) throw java.io.IOException("Saved file ka size match nahi hua")
                where = "Pictures/Jarvis"
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Jarvis")
                dir.mkdirs()
                val f = File(dir, name)
                f.writeBytes(bytes)
                if (f.length() != bytes.size.toLong()) throw java.io.IOException("Saved file ka size match nahi hua")
                where = f.parent ?: "app folder"
            }
            end(true, "${if (front) "Front" else "Back"} camera se photo kheench li aur $where mein save ho gayi.")
        } catch (e: Exception) {
            end(false, "Photo save nahi hui: ${e.message}")
        }
    }

    @Synchronized
    private fun end(success: Boolean, msg: String) {
        if (finished) return
        finished = true
        ok = success
        result = msg
        try { session?.close() } catch (_: Exception) {}
        try { camera?.close() } catch (_: Exception) {}
        try { jpeg?.close(); preview?.close() } catch (_: Exception) {}
        latch?.countDown()
        runOnUiThread { finish() }
        thread.quitSafely()
    }

    override fun onDestroy() {
        if (!finished) end(false, "Camera screen band ho gayi.")
        super.onDestroy()
    }
}
