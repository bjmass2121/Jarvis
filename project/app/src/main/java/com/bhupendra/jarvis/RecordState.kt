package com.bhupendra.jarvis

import android.content.ContentValues
import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch

/** Holds the one active audio/video recording so it survives screen changes and can be stopped by voice. */
object RecordState {
    @Volatile var active = false
    @Volatile var video = false
    @Volatile var startLatch: CountDownLatch? = null
    @Volatile var ok = false
    @Volatile var message = ""
    @Volatile var recorder: MediaRecorder? = null
    @Volatile var stopper: (() -> Unit)? = null
    @Volatile var startedAt = 0L
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var file: File? = null
    private var where = ""

    @Synchronized
    fun applyOutput(r: MediaRecorder, ctx: Context, forVideo: Boolean) {
        val name = (if (forVideo) "VID_" else "REC_") + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + (if (forVideo) ".mp4" else ".m4a")
        uri = null; file = null; pfd = null
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (forVideo) "video/mp4" else "audio/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (forVideo) "Movies/Jarvis" else "Music/Jarvis")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val base = if (forVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val u = ctx.contentResolver.insert(base, cv) ?: throw java.io.IOException("Gallery entry nahi bani")
            uri = u
            pfd = ctx.contentResolver.openFileDescriptor(u, "w") ?: throw java.io.IOException("File nahi khuli")
            r.setOutputFile(pfd!!.fileDescriptor)
            where = if (forVideo) "Movies/Jarvis" else "Music/Jarvis"
        } else {
            val dir = File(ctx.getExternalFilesDir(if (forVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC), "Jarvis")
            dir.mkdirs()
            val f = File(dir, name)
            file = f
            r.setOutputFile(f.absolutePath)
            where = dir.absolutePath
        }
    }

    @Synchronized
    fun begin(r: MediaRecorder, forVideo: Boolean) {
        recorder = r; video = forVideo; active = true; startedAt = SystemClock.elapsedRealtime()
    }

    @Synchronized
    fun discard(ctx: Context) {
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        uri?.let { try { ctx.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
        file?.delete()
        uri = null; file = null; active = false
    }

    @Synchronized
    fun stop(ctx: Context): String {
        if (!active) return "Abhi koi recording nahi chal rahi."
        val r = recorder
        var err: String? = null
        try { r?.stop() } catch (e: RuntimeException) { err = "recording sahi se nahi ruki ya bahut chhoti thi" }
        try { r?.release() } catch (_: Exception) {}
        recorder = null
        val s = stopper
        stopper = null
        try { s?.invoke() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        var size = 0L
        val u = uri
        val f = file
        try {
            if (u != null) {
                if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                size = ctx.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } ?: 0L
            } else if (f != null) size = f.length()
        } catch (e: Exception) { err = err ?: (e.message ?: "file check nahi hui") }
        active = false
        uri = null; file = null
        val kind = if (video) "Video" else "Audio"
        return if (err == null && size > 0) "$kind recording $seconds second ki save ho gayi: $where."
        else "$kind recording save hona verify nahi hua: ${err ?: "file khali hai"}."
    }
}
