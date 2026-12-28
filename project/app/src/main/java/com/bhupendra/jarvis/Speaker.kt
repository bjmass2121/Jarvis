package com.bhupendra.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object Speaker : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = ArrayList<Pair<String, (() -> Unit)?>>()
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()
    private var counter = 0
    private val queued = java.util.concurrent.atomic.AtomicInteger()
    var replyVolume: Int
        get() = JarvisApp.app.getSharedPreferences("jarvis_voice", 0).getInt("reply_volume", 100)
        set(value) { JarvisApp.app.getSharedPreferences("jarvis_voice", 0).edit().putInt("reply_volume", value.coerceIn(0, 100)).apply() }
    private fun volumeParams() = android.os.Bundle().apply {
        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, replyVolume / 100f)
    }
    private fun externalAudio(): Boolean = try {
        val am = JarvisApp.app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        }
    } catch (_: Exception) { false }

    /** Alarm stream keeps replies independent of media volume; headphones use media so the voice stays in the earbuds. */
    private fun applyRoute(t: TextToSpeech) {
        if (android.os.Build.VERSION.SDK_INT < 21) return
        val usage = if (externalAudio()) android.media.AudioAttributes.USAGE_MEDIA else android.media.AudioAttributes.USAGE_ALARM
        try {
            t.setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
        } catch (_: Exception) { }
    }

    fun pending() = queued.get()
    @Volatile var lastText = ""

    fun applyVoiceProfile() {
        val t = tts ?: return
        val (speechRate, pitch) = when (Prefs.voiceProfile) {
            "calm" -> 0.92f to 0.88f
            "witty" -> 1.12f to 1.03f
            else -> 1.05f to 0.95f
        }
        t.setSpeechRate(speechRate)
        t.setPitch(pitch)
    }

    fun init(c: Context) { if (tts == null) tts = TextToSpeech(c.applicationContext, this) }

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        val hi = Locale("hi", "IN")
        val r = t.setLanguage(hi)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale("en", "IN"))
        applyRoute(t)
        val profile = Prefs.voiceProfile
        val (speechRate, pitch) = when (profile) {
            "calm" -> 0.92f to 0.88f
            "witty" -> 1.12f to 1.03f
            else -> 1.05f to 0.95f
        }
        t.setSpeechRate(speechRate)
        t.setPitch(pitch)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { if (id?.startsWith("s") == true || id?.startsWith("q") == true) Duck.on("speech:$id") }
            override fun onStop(id: String?, interrupted: Boolean) { if (id != null) Duck.off("speech:$id") }
            override fun onDone(id: String?) { if (id?.startsWith("q") == true) queued.decrementAndGet(); finish(id) }
            @Deprecated("") override fun onError(id: String?) { finish(id) }
            override fun onError(id: String?, code: Int) { if (id?.startsWith("q") == true) queued.decrementAndGet(); finish(id) }
        })
        ready = true
        val p = ArrayList(pending); pending.clear()
        p.forEach { say(it.first, it.second) }
    }

    private fun finish(id: String?) {
        if (id != null) Duck.off("speech:$id")
        val cb = id?.let { callbacks.remove(it) } ?: return
        JarvisApp.main.post(cb)
    }

    /** Speak text; onDone runs on main thread after speech completes. */
    fun say(text: String, onDone: (() -> Unit)? = null) {
        val t = tts
        if (t == null || !ready) { pending += text to onDone; return }
        val clean = SpokenTime.convert(text).replace(Regex("[*#`_>|]"), " ").replace(Regex("https?://\\S+"), "link").trim()
        lastText = clean
        if (clean.isEmpty()) { onDone?.let { JarvisApp.main.post(it) }; return }
        applyRoute(t)
        val id = "s${counter++}"
        if (onDone != null) callbacks[id] = onDone
        t.speak(clean.take(3900), TextToSpeech.QUEUE_FLUSH, volumeParams(), id)
    }

    private fun clean(text: String) = SpokenTime.convert(text).replace(Regex("[*#`_>|]"), " ").replace(Regex("https?://\\S+"), "link").trim()

    /** Queue a sentence behind whatever is already speaking (used for streamed replies). */
    fun enqueue(text: String) {
        val t = tts
        if (t == null || !ready) { pending += text to null; return }
        val c = clean(text); if (c.isEmpty()) return
        applyRoute(t)
        lastText = lastText + " " + c
        queued.incrementAndGet()
        t.speak(c.take(3900), TextToSpeech.QUEUE_ADD, volumeParams(), "q${counter++}")
    }

    /** Run cb on the main thread once everything queued so far has been spoken. */
    fun whenIdle(cb: () -> Unit) {
        val t = tts
        if (t == null || !ready) { JarvisApp.main.post(cb); return }
        val id = "u${counter++}"
        callbacks[id] = cb
        t.playSilentUtterance(1, TextToSpeech.QUEUE_ADD, id)
    }

    fun stop() { lastText = "";
        queued.set(0)
        tts?.stop()
        Duck.clearSpeech()
        callbacks.clear()
    }
    val speaking get() = tts?.isSpeaking == true
}
