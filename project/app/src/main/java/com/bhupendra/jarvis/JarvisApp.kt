package com.bhupendra.jarvis

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

class JarvisApp : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        Prefs.init(this)
        try { Backup.restoreIfNeeded() } catch (_: Exception) { }
        Speaker.init(this)
        try { AutomationRules.rescheduleTimed(this) } catch (_: Exception) { }
        try { HealthGuardian.startupCheck(this) } catch (_: Exception) { }
        Thread { try { Providers.retryPending() } catch (_: Exception) { } }.start()
    }
    companion object {
        lateinit var app: JarvisApp
        val main = Handler(Looper.getMainLooper())
    }
}

object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { if (!::sp.isInitialized) sp = c.applicationContext.getSharedPreferences("jarvis", 0) }

    const val DEFAULT_MODEL = "gemini-4-hydrogen"
    val FALLBACK_MODELS = listOf("gemini-flash-latest", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite")
    const val IMAGE_MODEL = "gemini-3.1-flash-image"

    /** One or more Gemini keys, separated by new lines (a single old key still works). */
    var keysRaw: String
        get() = sp.getString("key", "")!!.trim()
        set(v) = sp.edit().putString("key", v.trim()).apply()
    var apiKey: String
        get() = KeyPool.first()
        set(v) { keysRaw = v }
    var model: String
        get() = sp.getString("model", DEFAULT_MODEL)!!.ifBlank { DEFAULT_MODEL }
        set(v) = sp.edit().putString("model", v.trim()).apply()
    var userName: String
        get() = sp.getString("name", "Boss")!!.ifBlank { "Boss" }
        set(v) = sp.edit().putString("name", v.trim()).apply()
    var language: String
        get() = sp.getString("lang", "hi-IN")!!
        set(v) = sp.edit().putString("lang", v).apply()
    var preferOfflineSpeech: Boolean
        get() = sp.getBoolean("prefer_offline_speech", false)
        set(v) = sp.edit().putBoolean("prefer_offline_speech", v).apply()
    var voiceRoutines: String
        get() = sp.getString("voice_routines", "[]")!!
        set(v) = sp.edit().putString("voice_routines", v).apply()
    var voiceProfile: String
        get() = sp.getString("voice_profile", "professional")!!.lowercase().ifBlank { "professional" }
        set(v) = sp.edit().putString("voice_profile", v.lowercase()).apply()
    var chatModel: String
        get() = sp.getString("chat_model", "")!!
        set(v) = sp.edit().putString("chat_model", v).apply()
    var chatSearch: Boolean
        get() = sp.getBoolean("chat_search", false)
        set(v) = sp.edit().putBoolean("chat_search", v).apply()
    var strictMode: Boolean
        get() = sp.getBoolean("strict_mode", true)
        set(v) = sp.edit().putBoolean("strict_mode", v).apply()
    var continueMode: Boolean
        get() = sp.getBoolean("continue_mode", false)
        set(v) = sp.edit().putBoolean("continue_mode", v).apply()
    var fastWake: Boolean
        get() = sp.getBoolean("fast_wake", false)
        set(v) = sp.edit().putBoolean("fast_wake", v).apply()
    var autoSkipAds: Boolean
        get() = sp.getBoolean("auto_skip_ads", true)
        set(v) = sp.edit().putBoolean("auto_skip_ads", v).apply()
    var showHand: Boolean
        get() = sp.getBoolean("show_hand", true)
        set(v) = sp.edit().putBoolean("show_hand", v).apply()
    var skipCount: Int
        get() = sp.getInt("skip_count", 0)
        set(v) = sp.edit().putInt("skip_count", v).apply()
    var wakeEnabled: Boolean
        get() = sp.getBoolean("wake", true)
        set(v) = sp.edit().putBoolean("wake", v).apply()
    var repo: String
        get() = sp.getString("repo", "bjmass2121/Jarvis")!!.ifBlank { "bjmass2121/Jarvis" }
        set(v) = sp.edit().putString("repo", v.trim()).apply()
    var screenLive: Boolean
        get() = sp.getBoolean("screen_live", false)
        set(v) = sp.edit().putBoolean("screen_live", v).apply()
    var wakeConf: Int
        get() = sp.getInt("wconf4", 78)
        set(v) { sp.edit().putInt("wconf4", v.coerceIn(60, 95)).apply() }
    var serviceWanted: Boolean
        get() = sp.getBoolean("svc", false)
        set(v) = sp.edit().putBoolean("svc", v).apply()

    var memories: List<String>
        get() {
            val a = JSONArray(sp.getString("mem", "[]"))
            return (0 until a.length()).map { a.getString(it) }
        }
        set(v) = sp.edit().putString("mem", JSONArray(v.takeLast(40)).toString()).apply()
    fun remember(fact: String) { memories = memories + fact }
    fun forget(fact: String): Int {
        val before = memories
        val after = before.filterNot { it.contains(fact, true) }
        memories = after
        return before.size - after.size
    }
}

enum class JState { OFF, WAITING, LISTENING, THINKING, SPEAKING }

/** Simple event bus between service and UI. */
object Bus {
    data class Msg(val who: String, val text: String)
    val log = ArrayList<Msg>()
    @Volatile var logVersion = 0
    var state = JState.OFF
        private set
    var hint: String = ""
        private set
    private val listeners = mutableListOf<() -> Unit>()

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun fire() = JarvisApp.main.post { listeners.toList().forEach { it() } }

    fun say(who: String, text: String) {
        synchronized(log) { log += Msg(who, text); while (log.size > 120) log.removeAt(0); logVersion++ }
        fire()
    }
    fun state(s: JState, h: String = "") { state = s; hint = h; fire() }
}
