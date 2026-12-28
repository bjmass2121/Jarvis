package com.bhupendra.jarvis

import org.json.JSONArray
import org.json.JSONObject

/** Remembers what Jarvis did (commands and results) so it can answer "what did I do" and keep context between commands. */
object ActionLog {
    private val sp get() = JarvisApp.app.getSharedPreferences("action_log", 0)
    @Volatile var lastApp = ""
    @Volatile var lastAppAt = 0L

    fun noteApp(label: String) { lastApp = label; lastAppAt = System.currentTimeMillis() }

    /** The app Jarvis opened in the last 10 minutes, if any. */
    fun freshApp(): Device.AppInfo? {
        if (lastApp.isBlank() || System.currentTimeMillis() - lastAppAt > 10 * 60_000L) return null
        return Device.findApp(lastApp)
    }

    fun add(cmd: String, reply: String) {
        if (cmd.isBlank()) return
        val a = try { JSONArray(sp.getString("log", "[]")) } catch (_: Exception) { JSONArray() }
        val sensitive = sensitiveCommand(cmd)
        val c0 = if (sensitive) "[sensitive action]" else cmd
        val r0 = if (sensitive) "[details hidden]" else reply
        a.put(JSONObject().put("t", System.currentTimeMillis()).put("c", c0.take(160)).put("r", r0.take(200)))
        val out = JSONArray()
        for (i in maxOf(0, a.length() - 60) until a.length()) out.put(a.get(i))
        sp.edit().putString("log", out.toString()).apply()
    }

    private fun sensitiveCommand(cmd: String): Boolean =
        Regex("(?i)\\b(call|dial|sms|send|message|whatsapp|reply|remember|forget|password|passcode|otp|pin|type text|clipboard|copy)\\b")
            .containsMatchIn(cmd) ||
            (Regex("(?i)(password|passcode|\\bpin\\b|keypad|\\bdal\\b|\\bdaal\\b|enter|fresh|press|tap)").containsMatchIn(cmd) &&
                Regex("\\d{2,}|\\*{2,}|\\b(two|three|four|five|six|seven|eight|nine|zero)\\b").containsMatchIn(cmd))

    class Entry(val time: Long, val cmd: String, val reply: String)

    fun recent(n: Int): List<Entry> {
        val a = try { JSONArray(sp.getString("log", "[]")) } catch (_: Exception) { JSONArray() }
        val list = (0 until a.length()).map { a.getJSONObject(it) }.map {
            val cmd = it.optString("c")
            if (sensitiveCommand(cmd)) Entry(it.optLong("t"), "[sensitive action]", "[details hidden]")
            else Entry(it.optLong("t"), cmd, it.optString("r"))
        }
        return list.takeLast(n)
    }

    fun today(): List<Entry> {
        val start = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        return recent(60).filter { it.time >= start }
    }

    fun clear() { sp.edit().remove("log").apply() }

    fun summary(n: Int): String {
        val f = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
        val items = recent(n)
        if (items.isEmpty()) return "Abhi tak koi kaam record nahi hua."
        return items.joinToString("\n") { f.format(java.util.Date(it.time)) + " - " + it.cmd + " -> " + it.reply.take(80) }
    }

    fun forPrompt(): String {
        val items = recent(6)
        if (items.isEmpty()) return "koi nahi"
        return items.joinToString("; ") { "'" + it.cmd.take(60) + "' -> " + it.reply.take(60) }
    }

    /** Answers questions like "abhi tak kya kya kiya" from the saved log, without internet. */
    fun answer(raw: String): String? {
        val t = raw.lowercase()
        if (Regex("\\b(today|aaj|आज)\\b.*\\b(history|kya kiya|actions?|kaam|did)\\b|\\b(history|actions?)\\b.*\\b(today|aaj|आज)\\b|what did (?:jarvis|you) do today").containsMatchIn(t)) {
            val items = today().takeLast(10).reversed()
            if (items.isEmpty()) return "Aaj abhi tak koi command record nahi hui."
            val f = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
            return "Aaj ke ${items.size} recent kaam: " + items.joinToString(". ") {
                f.format(java.util.Date(it.time)) + " par " + it.cmd.take(60) + ", natija " + it.reply.take(60)
            }
        }
        val asks = Regex("kya kya kiya|kya kiya (tha|maine|abhi)|pichla (command|kaam|action)|last (command|action)|abhi tak (kya|maine)|history (batao|dikhao)|maine (kya|kaun)|kya search kiya|kya open kiya|kya chalaya|kya change kiya|क्या क्या किया|पिछला (कमांड|काम)|अभी तक क्या")
        if (!asks.containsMatchIn(t)) return null
        val items = recent(5)
        if (items.isEmpty()) return "Abhi tak koi kaam record nahi hua."
        val f = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
        return "Pichle kaam: " + items.reversed().joinToString(". ") { f.format(java.util.Date(it.time)) + " par " + it.cmd.take(60) + ", natija " + it.reply.take(60) }
    }
}
