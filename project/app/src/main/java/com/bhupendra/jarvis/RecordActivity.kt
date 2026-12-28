package com.bhupendra.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.bhupendra.jarvis.Ui.dp

/** Starts a real audio or video recording. Audio keeps running after this screen closes; video needs this screen open. */
class RecordActivity : Activity() {
    private var wantVideo = false
    private var front = false
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reported = false
    private lateinit var info: TextView
    private val thread = HandlerThread("jarvis-record").also { it.start() }
    private val h = Handler(thread.looper)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        wantVideo = intent.getBooleanExtra("video", false)
        front = intent.getBooleanExtra("front", false)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(Ui.BG); setPadding(dp(24), dp(24), dp(24), dp(24)) }
        info = Ui.text(this, if (wantVideo) "Video recording shuru ho rahi hai..." else "Audio recording shuru ho rahi hai...", 18f, Ui.TEXT, true).apply { gravity = Gravity.CENTER }
        root.addView(info)
        root.addView(Ui.button(this, "Recording roko", true) {
            Thread {
                val m = RecordState.stop(applicationContext)
                runOnUiThread { info.text = m; finish() }
            }.start()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        setContentView(root)
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.RECORD_AUDIO
        if (wantVideo && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.CAMERA
        if (need.isEmpty()) go() else requestPermissions(need.toTypedArray(), 81)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) go()
        else fail("Recording ke liye permission nahi mili. Phone Settings > Apps > Jarvis > Permissions mein Microphone/Camera allow kijiye.")
    }

    private fun report(success: Boolean, msg: String) {
        if (reported) return
        reported = true
        RecordState.ok = success
        RecordState.message = msg
        RecordState.startLatch?.countDown()
    }

    private fun fail(msg: String) {
        RecordState.discard(applicationContext)
        report(false, msg)
        runOnUiThread { info.text = msg; finish() }
    }

    private fun go() { if (wantVideo) startVideo() else startAudio() }

    @Suppress("DEPRECATION")
    private fun startAudio() {
        try {
            val r = MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128000)
            r.setAudioSamplingRate(44100)
            RecordState.applyOutput(r, applicationContext, false)
            r.prepare()
            r.start()
            RecordState.begin(r, false)
            report(true, "Audio recording shuru ho gayi. Rokne ke liye 'stop recording' boliye ya notification mein 'Recording roko' dabaiye.")
            finish()
        } catch (e: Exception) {
            fail("Audio recording shuru nahi hui: ${e.message}. Shayad microphone doosri app use kar rahi hai.")
        }
    }

    @Suppress("DEPRECATION")
    private fun startVideo() {
        var rec: MediaRecorder? = null
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing }
                ?: return fail(if (front) "Front camera nahi mila." else "Back camera nahi mila.")
            val ch = cm.getCameraCharacteristics(id)
            val sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fail("Camera ki settings nahi padh paya.")
            val sizes = map.getOutputSizes(MediaRecorder::class.java)
            val size = sizes.filter { it.width <= 1280 && it.height <= 720 }.maxByOrNull { it.width.toLong() * it.height } ?: sizes.first()
            val r = MediaRecorder()
            rec = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            RecordState.applyOutput(r, applicationContext, true)
            r.setVideoEncodingBitRate(6_000_000)
            r.setVideoFrameRate(30)
            r.setVideoSize(size.width, size.height)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(128000)
            r.setAudioSamplingRate(44100)
            r.setOrientationHint(sensor)
            r.prepare()
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(c: CameraDevice) {
                    camera = c
                    try {
                        c.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                try {
                                    val rb = c.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                                    rb.addTarget(r.surface)
                                    rb.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                                    s.setRepeatingRequest(rb.build(), null, h)
                                    r.start()
                                    RecordState.begin(r, true)
                                    RecordState.stopper = { closeCamera(); runOnUiThread { finish() } }
                                    report(true, "${if (front) "Front" else "Back"} camera se video recording shuru ho gayi. Rokne ke liye 'stop recording' boliye ya Jarvis screen par 'Recording roko' dabaiye. Video ke dauran ye screen khuli rehni chahiye.")
                                    runOnUiThread { info.text = "Video recording chal rahi hai" }
                                } catch (e: Exception) { fail("Video recording shuru nahi hui: ${e.message}") }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) { fail("Video camera session nahi bana.") }
                        }, h)
                    } catch (e: Exception) { fail("Video camera error: ${e.message}") }
                }
                override fun onDisconnected(c: CameraDevice) {
                    c.close()
                    if (RecordState.active) Thread { RecordState.stop(applicationContext) }.start() else fail("Camera disconnect ho gaya.")
                }
                override fun onError(c: CameraDevice, error: Int) {
                    c.close()
                    if (RecordState.active) Thread { RecordState.stop(applicationContext) }.start()
                    else fail("Camera nahi khula (error $error). Shayad koi aur app camera use kar rahi hai.")
                }
            }, h)
        } catch (e: SecurityException) {
            fail("Camera ya microphone permission nahi mili.")
        } catch (e: Exception) {
            try { rec?.release() } catch (_: Exception) {}
            fail("Video recording shuru nahi hui: ${e.message}")
        }
    }

    private fun closeCamera() {
        try { session?.close() } catch (_: Exception) {}
        try { camera?.close() } catch (_: Exception) {}
        session = null; camera = null
    }

    override fun onDestroy() {
        if (!reported) report(false, "Recording screen band ho gayi.")
        if (wantVideo && RecordState.active) Thread { RecordState.stop(applicationContext) }.start()
        closeCamera()
        thread.quitSafely()
        super.onDestroy()
    }
}
