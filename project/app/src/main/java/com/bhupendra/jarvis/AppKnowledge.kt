package com.bhupendra.jarvis

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What Jarvis has learned about each app, kept on the phone: which controls exist (also ones that were hidden behind menus or scrolling) and which step lists worked for a task. Only control labels are stored, never message text. */
object AppKnowledge {
    private val lock = Any()
    private val cache = HashMap<String, JSONObject>()
    @Volatile private var lastLearn = 0L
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
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLearn < 5000) return
        lastLearn = now
        Thread { try { learn(acc) } catch (_: Exception) { } }.start()
    }

    private fun learn(acc: JarvisAccessibility) {
        val (pkg, items) = acc.controlsSnapshot()
        if (skip(pkg) || items.isEmpty()) return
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

    private fun currentScreenMap(query: String): String {
        val acc = JarvisAccessibility.instance
            ?: return "Current app ka screen map padhne ke liye Setup mein Jarvis Control (Accessibility) on kijiye."
        val pkg = acc.foregroundPkg()
        if (pkg == "unknown") return "Abhi koi readable app screen foreground mein nahi hai."
        if (GameAgent.isBlocked(pkg, "")) return "Ye secure/payment app lagta hai; main iska screen map nahi padhunga."
        val app = try {
            val info = JarvisApp.app.packageManager.getApplicationInfo(pkg, 0)
            JarvisApp.app.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) { pkg }
        val dm = acc.resources.displayMetrics
        val width = dm.widthPixels.coerceAtLeast(1)
        val height = dm.heightPixels.coerceAtLeast(1)
        val lines = acc.screenItems().asSequence()
            .filter { (it.clickable || it.node.isCheckable) && !it.node.isPassword && !it.node.isEditable }
            .mapNotNull {
                val label = it.label.trim().replace(Regex("\\s+"), " ").take(70)
                if (label.isBlank()) null else {
                    val state = if (it.node.isCheckable) if (it.node.isChecked) " ON" else " OFF" else ""
                    "$label @${it.cx * 100 / width}%,${it.cy * 100 / height}%$state"
                }
            }
            .distinct().take(24).toList()
        val known = recall(pkg, query).trim()
        val live = if (lines.isEmpty()) "Abhi visible controls ke labels nahi mile."
            else "Is screen par dikh rahe buttons/controls aur unki jagah:\n" + lines.joinToString("\n")
        val history = known.removePrefix("MEMORY of this app (learned earlier, may be outdated):").trim()
        return buildString {
            append("$app khula hai.\n").append(live)
            if (history.isNotBlank()) append("\n\nIs app mein pehle dekhe gaye controls/kaam (screen badalne par ho sakte hain):\n").append(history)
            append("\n\nIcon ya button ka matlab samajhne ke liye bolo: “screen samjhao”.")
        }.take(4000)
    }

    private fun explainCurrentScreen(): String {
        val acc = JarvisAccessibility.instance
            ?: return "Screen samajhne ke liye Setup mein Jarvis Control (Accessibility) on kijiye."
        if (GameAgent.isBlocked(acc.foregroundPkg(), "")) return "Ye secure/payment app lagta hai; main iska screen analysis nahi karunga."
        if (Prefs.apiKey.isBlank()) return "Screen ke icons ka matlab batane ke liye Setup mein AI key chahiye. Button names aur positions offline dekhne ke liye bolo: “screen par kya hai”."
        return Brain.visionAsk("Explain the visible Android screen in the user's language. Identify the app, current page purpose, visible controls, and where common settings or buttons are. Do not repeat passwords, message contents, names, phone numbers, or other private text. Distinguish visible facts from guesses.")
    }

    fun handle(text: String): String? {
        val t = text.lowercase()
        if (Regex("(?:screen|स्क्रीन).*(?:samjhao|samjha|explain|meaning|matlab)|(?:explain|describe).*(?:screen|स्क्रीन)").containsMatchIn(t))
            return explainCurrentScreen()
        val asksMap = Regex(
            "(?:\\b(?:screen|app)\\s+map\\b|" +
                "\\b(?:where|kahan|kaha|kidhar)\\b.*\\b(?:settings?|buttons?|controls?|options?|menu|app|screen)\\b|" +
                "\\b(?:settings?|buttons?|controls?|options?|menu)\\b.*\\b(?:where|kahan|kaha|kidhar)\\b|" +
                "\\b(?:what|kya|kaun|which)\\b.*\\b(?:this app|current app|is app|iss app|screen|buttons?|controls?|settings?|features|options?)\\b|" +
                "\\b(?:this app|current app|is app|iss app|screen)\\b.*\\b(?:kya|kaun|what|features|controls?|buttons?|settings?|options?)\\b|" +
                "सेटिंग.*(?:कहाँ|कहा|किधर)|(?:ऐप|स्क्रीन).*(?:क्या|कौन|बटन|सेटिंग)"
        ).containsMatchIn(t)
        if (asksMap) return currentScreenMap(t)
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
