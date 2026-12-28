package com.bhupendra.jarvis

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/** Offline "Jarvis" wake word using Vosk (small Indian-English model). */
/** Joins letters that were spoken one by one ("r e e l" -> "reel"). */
object Speller {
    private val word = Regex("(?i)(?<![\\p{L}\\d])((?:[a-z]\\s+){1,}[a-z])(?![\\p{L}\\d])")
    fun fix(t: String): String = word.replace(t) { m ->
        val joined = m.groupValues[1].replace(Regex("\\s+"), "")
        if (joined.length >= 2) joined else m.value
    }
}

class WakeWord(private val onWake: () -> Unit) {
    companion object {
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
        @Volatile private var model: Model? = null
        @Volatile var lastInfo = ""
        fun dir(c: Context) = File(c.filesDir, "vosk-model")
        fun installed(c: Context) = File(dir(c), "am").exists() && File(dir(c), "conf").exists()

        /** Downloads + unzips the model. progress(0..100), done(errorOrNull). Runs on a background thread. */
        fun download(c: Context, progress: (Int) -> Unit, done: (String?) -> Unit) = thread {
            try {
                val tmp = File(c.cacheDir, "vosk.zip")
                val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 20000; conn.readTimeout = 60000
                val total = conn.contentLengthLong
                conn.inputStream.use { inp -> tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var n: Int; var got = 0L; var lastP = -1
                    while (inp.read(buf).also { n = it } > 0) {
                        out.write(buf, 0, n); got += n
                        val pc = if (total > 0) (got * 90 / total).toInt() else 0
                        if (pc != lastP) { lastP = pc; JarvisApp.main.post { progress(pc) } }
                    }
                } }
                val outDir = File(c.filesDir, "vosk-tmp"); outDir.deleteRecursively(); outDir.mkdirs()
                ZipInputStream(tmp.inputStream()).use { z ->
                    var e = z.nextEntry
                    while (e != null) {
                        val f = File(outDir, e.name)
                        if (!f.canonicalPath.startsWith(outDir.canonicalPath)) throw SecurityException("bad zip")
                        if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) } }
                        e = z.nextEntry
                    }
                }
                val inner = outDir.listFiles()?.firstOrNull { it.isDirectory && File(it, "am").exists() } ?: outDir
                dir(c).deleteRecursively()
                if (!inner.renameTo(dir(c))) throw IllegalStateException("model move failed")
                outDir.deleteRecursively(); tmp.delete()
                JarvisApp.main.post { progress(100); done(null) }
            } catch (e: Exception) {
                JarvisApp.main.post { done(e.message ?: "download failed") }
            }
        }
    }

    private var service: SpeechService? = null
    private var rec: Recognizer? = null
    @Volatile private var active = false
    private var fired = false
    @Volatile private var startedAt = 0L
    private var partialHits = 0
    private val PHRASES = setOf("jarvis")
    private fun phrase(s: String) = s.trim().replace(Regex("\\s+"), " ")

    fun start(c: Context) {
        if (active) return
        active = true; fired = false; partialHits = 0; startedAt = SystemClock.uptimeMillis()
        thread {
            try {
                if (model == null) model = Model(dir(c).absolutePath)
                if (!active) return@thread
                val r = Recognizer(model, 16000f, "[\"jarvis\", \"travis\", \"harvest\", \"service\", \"marvin\", \"garbage\", \"nervous\", \"[unk]\"]")
                r.setWords(true); r.setPartialWords(true)
                rec = r
                val s = SpeechService(r, 16000f)
                service = s
                JarvisApp.main.post {
                    if (!active) { stop(); return@post }
                    s.startListening(object : org.vosk.android.RecognitionListener {
                        override fun onPartialResult(h: String?) = checkPartial(h)
                        override fun onResult(h: String?) = check(h, "text")
                        override fun onFinalResult(h: String?) = check(h, "text")
                        override fun onError(e: Exception?) { Bus.say("system", "Wake word error: ${e?.message}") }
                        override fun onTimeout() {}
                    })
                }
            } catch (e: Exception) {
                active = false
                JarvisApp.main.post { Bus.say("system", "The wake word could not start: ${e.message}") }
            }
        }
    }

    /** Fires as soon as the partial transcript is just "jarvis" (about 0.4 s), instead of waiting for the sentence to end. */
    private fun checkPartial(h: String?) {
        if (!Prefs.fastWake || h == null || fired || !active) return
        if (SystemClock.uptimeMillis() - startedAt < 150) return
        val o = try { JSONObject(h) } catch (_: Exception) { return }
        val p = o.optString("partial").trim()
        if (phrase(p) !in PHRASES) { partialHits = 0; return }
        if (Speaker.speaking && Speaker.lastText.contains("jarvis", true)) return
        partialHits++
        if (partialHits >= 1) {
            lastInfo = "$p (fast)"
            fired = true
            stop()
            JarvisApp.main.post(onWake)
        }
    }

    fun isActive() = active && service != null

    private fun hint(msg: String) { if (Bus.state == JState.WAITING) Bus.state(JState.WAITING, msg) }

    private fun check(h: String?, key: String) {
        if (h == null || fired || !active || key == "partial") return
        if (SystemClock.uptimeMillis() - startedAt < 150) return
        val o = try { JSONObject(h) } catch (_: Exception) { return }
        val text = o.optString("text").trim()
        if (phrase(text) !in PHRASES) return
        if (Speaker.speaking && Speaker.lastText.contains("jarvis", true)) return
        lastInfo = text
        fired = true
        stop()
        JarvisApp.main.post(onWake)
    }

    fun stop() {
        active = false
        try { service?.stop(); service?.shutdown() } catch (_: Exception) {}
        service = null
        try { rec?.close() } catch (_: Exception) {}
        rec = null
    }
}

/** Google speech recognizer for the actual command (understands Hindi + English). */
class CommandEar(private val c: Context, private val onText: (String) -> Unit, private val onFail: (Int) -> Unit) {
    private var sr: SpeechRecognizer? = null
    private var done = false
    private var ready = false
    private val guard = android.os.Handler(android.os.Looper.getMainLooper())
    private val noStart = Runnable { if (!done && !ready) { done = true; destroy(); onFail(SpeechRecognizer.ERROR_CLIENT) } }
    private val noResult = Runnable { if (!done) { done = true; destroy(); onFail(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) } }

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { onFail(-1); return }
        done = false; ready = false
        val r = if (Prefs.preferOfflineSpeech && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(c)
        } else {
            SpeechRecognizer.createSpeechRecognizer(c)
        }
        sr = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { ready = true; guard.removeCallbacks(noStart); Bus.state(JState.LISTENING, "Boliye...") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) { level = v }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { Bus.state(JState.THINKING, "samajh raha hoon") }
            override fun onError(e: Int) { if (!done) { done = true; destroy(); onFail(e) } }
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { Bus.state(JState.LISTENING, it) }
            }
            override fun onEvent(t: Int, b: Bundle?) {}
            override fun onResults(b: Bundle?) {
                if (done) return
                done = true
                val candidates = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val scores = b?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val best = scores?.indices?.filter { it < candidates.size && scores[it] >= 0f }?.maxByOrNull { scores[it] } ?: 0
                val t = candidates.getOrNull(best).orEmpty()
                val raw = scores?.getOrNull(best) ?: -1f
                lastConfidence = if (raw > 0f) raw else -1f
                destroy()
                val fixed = Speller.fix(t)
                if (fixed.isBlank() || (lastConfidence > 0f && lastConfidence < 0.08f)) onFail(SpeechRecognizer.ERROR_NO_MATCH) else onText(fixed)
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.language)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Prefs.language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, Prefs.preferOfflineSpeech)
            .putExtra("android.speech.extra.ADDITIONAL_LANGUAGES", arrayOf("en-IN", "hi-IN", "en-US"))
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        r.startListening(i)
        guard.postDelayed(noStart, 6000)
        guard.postDelayed(noResult, 20000)
    }

    fun destroy() {
        guard.removeCallbacks(noStart); guard.removeCallbacks(noResult)
        try { sr?.destroy() } catch (_: Exception) {}
        sr = null
    }

    companion object {
        @Volatile var level = 0f; @Volatile var lastConfidence = -1f
        fun release() {}
    }
}
