package com.bhupendra.jarvis

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** What Jarvis has learned about each app, kept on the phone: which controls exist (also ones that were hidden behind menus or scrolling) and which step lists worked for a task. Only control labels are stored, never message text. */
object AppKnowledge {
    private val lock = Any()
    private val cache = HashMap<String, JSONObject>()
    @Volatile private var lastLearn = 0L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val learnQueued = AtomicBoolean(false)
    private val dir: File get() = File(JarvisApp.app.filesDir, "appknow").also { it.mkdirs() }
    private fun file(pkg: String) = File(dir, pkg.filter { it.isLetterOrDigit() || it == '.' || it == '_' } + ".json")

    var enabled: Boolean
        get() = !File(dir, ".off").exists()
        set(v) { val f = File(dir, ".off"); if (v) f.delete() else try { f.writeText("off") } catch (_: Exception) { } }

    private fun skip(pkg: String) = pkg == "unknown" || pkg == JarvisApp.app.packageName ||
        Regex("inputmethod|keyboard|systemui|launcher|gboard").containsMatchIn(pkg.lowercase()) || GameAgent.isBlocked(pkg, "")

    private fun load(pkg: String): JSONObject = cache.getOrPut(pkg) {
        try { JSONObject(file(pkg).readText()) } catch (_: Exception) { JSONObject().put("pkg", pkg).put("controls", JSONObject()).put("howto", JSONArray()) }
    }
    private fun save(pkg: String) { try { file(pkg).writeText(load(pkg).toString()) } catch (_: Exception) { } }
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()

    fun scheduleLearn(acc: JarvisAccessibility) {
        if (!enabled || !learnQueued.compareAndSet(false, true)) return
        // Accessibility window/node APIs belong on the service's main thread. Coalesce
        // bursts of content-change events so they cannot flood the main-thread queue.
        main.post {
            try {
                if (!enabled) return@post
                val now = SystemClock.elapsedRealtime()
                if (now - lastLearn < 5000) return@post
                lastLearn = now
                val (pkg, items) = try { acc.controlsSnapshot() } catch (_: Exception) { return@post }
                if (skip(pkg) || items.isEmpty()) return@post
                Thread { try { learn(pkg, items) } catch (_: Exception) { } }
                    .apply { isDaemon = true; name = "app-knowledge-save"; start() }
            } finally {
                learnQueued.set(false)
            }
        }
    }

    private fun learn(pkg: String, items: List<Triple<String, Boolean, Boolean>>) {
        synchronized(lock) {
            val o = load(pkg); val c = o.getJSONObject("controls")
            for ((label, visible, toggle) in items) {
                val e = c.optJSONObject(label) ?: JSONObject().put("n", 0).put("vis", 0).put("hid", 0).put("sw", toggle).also { c.put(label, it) }
                e.put("n", e.optInt("n") + 1)
                if (visible) e.put("vis", e.optInt("vis") + 1) else e.put("hid", e.optInt("hid") + 1)
            }
            if (c.length() > 400) {
                val keys = c.keys().asSequence().toList().sortedBy { c.getJSONObject(it).optInt("n") }
                for (k in keys.take(c.length() - 400)) c.remove(k)
            }
            o.put("seen", o.optInt("seen") + 1); save(pkg)
        }
    }

    /** Text added to the screen-agent prompt: what is known about this app, so it does not have to find everything out again. */
    fun recall(pkg: String, goal: String): String {
        if (!enabled || skip(pkg)) return ""
        synchronized(lock) {
            if (!file(pkg).exists() && !cache.containsKey(pkg)) return ""
            val o = load(pkg); val c = o.getJSONObject("controls")
            val all = c.keys().asSequence().map { it to c.getJSONObject(it) }.toList()
            val common = all.sortedByDescending { it.second.optInt("n") }.take(30).joinToString(", ") { it.first }
            val hidden = all.filter { it.second.optInt("hid") > 0 && it.second.optInt("vis") == 0 }.sortedByDescending { it.second.optInt("hid") }.take(15).joinToString(", ") { it.first }
            val gw = words(goal)
            val how = o.getJSONArray("howto")
            val picks = (0 until how.length()).map { how.getJSONObject(it) }
                .map { h -> h to words(h.optString("goal")).count { it in gw } }
                .filter { it.second > 0 }.sortedByDescending { it.second }.take(2)
                .joinToString("\n") { (h, _) -> "- " + h.optString("goal") + ": " + (0 until h.getJSONArray("steps").length()).joinToString(" > ") { h.getJSONArray("steps").getString(it) } }
            val sb = StringBuilder()
            if (common.isNotBlank()) sb.append("\nKnown controls of this app: ").append(common).append('.')
            if (hidden.isNotBlank()) sb.append("\nControls seen earlier but not always visible (menu, scrolling or another screen): ").append(hidden).append('.')
            if (picks.isNotBlank()) sb.append("\nSteps that worked before for similar jobs:\n").append(picks)
            return if (sb.isEmpty()) "" else "\n\nMEMORY of this app (learned earlier, may be outdated):" + sb
        }
    }

    fun saveHowTo(pkg: String, goal: String, steps: List<String>) {
        if (!enabled || skip(pkg) || steps.isEmpty()) return
        synchronized(lock) {
            val o = load(pkg); val how = o.getJSONArray("howto"); val keep = JSONArray()
            val g = goal.lowercase().trim()
            for (i in 0 until how.length()) if (how.getJSONObject(i).optString("goal") != g) keep.put(how.get(i))
            keep.put(JSONObject().put("goal", g).put("steps", JSONArray(steps.takeLast(10))).put("at", System.currentTimeMillis()))
            val trimmed = JSONArray()
            for (i in maxOf(0, keep.length() - 12) until keep.length()) trimmed.put(keep.get(i))
            o.put("howto", trimmed); save(pkg)
        }
    }

    private fun summary(): String {
        val files = dir.listFiles { f -> f.name.endsWith(".json") }?.toList().orEmpty()
        if (files.isEmpty()) return "Abhi tak kisi app ke baare mein kuch yaad nahi hai. Jaise jaise aap apps use karenge ya main screen par kaam karunga, controls aur kaam karne ke tareeke yaad rahenge."
        val pm = JarvisApp.app.packageManager
        val lines = files.mapNotNull { f ->
            try {
                val o = JSONObject(f.readText()); val pkg = o.optString("pkg")
                val name = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
                name to (o.getJSONObject("controls").length() to o.getJSONArray("howto").length())
            } catch (_: Exception) { null }
        }.sortedByDescending { it.second.first }.take(12)
        return "Mujhe " + files.size + " apps ke baare mein kuch yaad hai" + (if (enabled) "" else " (abhi seekhna band hai)") + ":\n" +
            lines.joinToString("\n") { "- " + it.first + ": " + it.second.first + " controls, " + it.second.second + " kaam ke tareeke" } +
            "\nSirf button/option ke naam yaad rakhta hoon, messages ya personal text nahi. 'app memory bhool jao' bolkar sab hata sakte hain."
    }

    fun handle(text: String): String? {
        val t = text.lowercase()
        val mem = Regex("app memory|app knowledge|apps? ki yaad").containsMatchIn(t)
        if (mem && Regex("bhool|delete|clear|saaf|forget|hata|mita").containsMatchIn(t)) {
            dir.listFiles()?.forEach { if (it.name.endsWith(".json")) it.delete() }; synchronized(lock) { cache.clear() }
            return "App memory saaf kar di. Ab shuru se seekhunga."
        }
        if (mem && Regex("\\b(band|off|stop|pause)\\b").containsMatchIn(t)) { enabled = false; return "App memory band: ab naye apps ke baare mein nahi seekhunga (jo yaad hai wo wahi rahega)." }
        if (mem && Regex("\\b(chalu|on|start|resume)\\b").containsMatchIn(t)) { enabled = true; return "App memory chalu: apps ke controls aur kaam karne ke tareeke yaad rakhunga." }
        if (mem || Regex("\\b(kya|kaun)( kya)? (seekha|sikha)\\b|tumne .*(seekha|sikha)").containsMatchIn(t)) return summary()
        return null
    }
}
