package com.bhupendra.jarvis

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Reminders and scheduled commands that work with no AI and no internet: "10 minute baad ...", "kal subah 7 baje ...",
 * "roz shaam 6 baje ...", "somvar mangalvar ko ...". At the time, Jarvis wakes, speaks, and (for commands) runs them.
 */
object Reminders {
    class Rem(val id: Long, val at: Long, val kind: String, val text: String, val repeat: String, val hour: Int, val minute: Int)
    class Parsed(val at: Long, val repeat: String, val hour: Int, val minute: Int, val rest: String, val relative: Boolean)

    private val NUM = mapOf("ek" to 1.0, "one" to 1.0, "do" to 2.0, "two" to 2.0, "teen" to 3.0, "three" to 3.0, "char" to 4.0, "chaar" to 4.0, "four" to 4.0,
        "paanch" to 5.0, "panch" to 5.0, "five" to 5.0, "chhe" to 6.0, "chhah" to 6.0, "che" to 6.0, "six" to 6.0, "saat" to 7.0, "seven" to 7.0, "aath" to 8.0,
        "eight" to 8.0, "nau" to 9.0, "nine" to 9.0, "das" to 10.0, "ten" to 10.0, "gyarah" to 11.0, "barah" to 12.0, "pandrah" to 15.0, "fifteen" to 15.0,
        "bees" to 20.0, "twenty" to 20.0, "pachees" to 25.0, "tees" to 30.0, "thirty" to 30.0, "chalis" to 40.0, "forty" to 40.0, "paintalis" to 45.0,
        "pachas" to 50.0, "fifty" to 50.0, "saath" to 60.0, "aadha" to 0.5, "aadhe" to 0.5, "half" to 0.5, "dedh" to 1.5, "dhai" to 2.5, "sawa" to 1.25, "pauna" to 0.75)
    private val UNIT = mapOf("second" to 1.0 / 60, "seconds" to 1.0 / 60, "sec" to 1.0 / 60, "secs" to 1.0 / 60, "sekand" to 1.0 / 60,
        "minute" to 1.0, "minutes" to 1.0, "min" to 1.0, "mins" to 1.0, "minit" to 1.0, "mint" to 1.0,
        "ghanta" to 60.0, "ghante" to 60.0, "ghantey" to 60.0, "ghanto" to 60.0, "hour" to 60.0, "hours" to 60.0, "hr" to 60.0, "hrs" to 60.0,
        "din" to 1440.0, "day" to 1440.0, "days" to 1440.0, "hafta" to 10080.0, "hafte" to 10080.0, "week" to 10080.0, "weeks" to 10080.0)
    private val WD = mapOf("somvar" to 2, "somwar" to 2, "monday" to 2, "mangalvar" to 3, "mangalwar" to 3, "tuesday" to 3, "budhvar" to 4, "budhwar" to 4, "wednesday" to 4,
        "guruvar" to 5, "brihaspativar" to 5, "veervar" to 5, "thursday" to 5, "shukravar" to 6, "shukrawar" to 6, "friday" to 6, "shanivar" to 7, "shaniwar" to 7,
        "saturday" to 7, "ravivar" to 1, "itwar" to 1, "sunday" to 1)
    private val MONTHS = mapOf("jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12)

    private val numPat = """(\d+(?:\.\d+)?|""" + NUM.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    private val unitPat = "(" + UNIT.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    private val REL = Regex("""\b$numPat\s*$unitPat\s*(?:ke\s+)?(?:baad|bad|mein|me|later)\b""")
    private val REL2 = Regex("""\b(?:after|in)\s+$numPat\s*$unitPat\b""")
    private const val PART = "(subah|savere|dopahar|shaam|sham|raat|morning|afternoon|evening|night)"
    private val CLOCK = Regex("""\b(?:$PART\s+)?(\d{1,2})(?:[:.](\d{2}))?\s*(baje|bje|am|pm)\b""")
    private val CLOCK2 = Regex("""\b(\d{1,2}):(\d{2})\s*(am|pm)?(?!\d)""")
    private val PARTONLY = Regex("""\b$PART\b""")
    private val WDP = Regex("""\b(""" + WD.keys.sortedByDescending { it.length }.joinToString("|") + """)\b""")
    private val DATE1 = Regex("""\b(\d{1,2})\s*(?:tarikh|tareekh|date)\b""")
    private val DATE2 = Regex("""\b(\d{1,2})\s*(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\b""")
    private val DAILY = Regex("""\b(roz|rozana|daily|everyday|every day|har din|har roz)\b""")
    private val HAR = Regex("""\b(har|every)\b""")
    private val DAYW = Regex("""\b(kal|tomorrow|parso|aaj|today)\b""")

    private fun hoursFor(h: Int, part: String?, ampm: String?, dayGiven: Boolean): List<Int> {
        if (h > 23) return emptyList()
        if (ampm == "pm") return listOf(if (h < 12) h + 12 else h)
        if (ampm == "am") return listOf(if (h == 12) 0 else h)
        if (h >= 13) return listOf(h)
        return when (part) {
            "subah", "savere", "morning" -> listOf(if (h == 12) 0 else h)
            "dopahar", "afternoon" -> listOf(if (h == 12) 12 else if (h <= 6) h + 12 else h)
            "shaam", "sham", "evening" -> listOf(if (h == 12) 12 else h + 12)
            "raat", "night" -> listOf(if (h == 12) 0 else if (h >= 6) h + 12 else h)
            else -> if (dayGiven) listOf(if (h == 12) 12 else if (h <= 5) h + 12 else h) else listOf(h, (h + 12) % 24)
        }
    }

    private fun atFor(base: Calendar, h: Int, m: Int): Calendar = (base.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private fun plusDays(base: Calendar, d: Int): Calendar = (base.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, d) }

    fun nextAfter(repeat: String, h: Int, m: Int, from: Long): Long {
        val now = Calendar.getInstance().apply { timeInMillis = from }
        val dows = if (repeat.startsWith("dow:")) repeat.removePrefix("dow:").split(",").mapNotNull { it.toIntOrNull() }.toSet() else emptySet()
        for (k in 0..8) {
            val d = atFor(plusDays(now, k), h, m)
            if (d.timeInMillis > from && (repeat == "daily" || d.get(Calendar.DAY_OF_WEEK) in dows)) return d.timeInMillis
        }
        return from + 24 * 3600_000L
    }

    /** Finds the time in already-normalised text. Pure function (given "now"), so it can be unit tested. */
    fun parse(t: String, now: Calendar): Parsed? {
        val s = " $t "
        val rel = REL.find(s) ?: REL2.find(s)
        if (rel != null) {
            val n = rel.groupValues[1]; val u = rel.groupValues[2]
            val v = n.toDoubleOrNull() ?: NUM[n] ?: return null
            val minutes = v * (UNIT[u] ?: return null)
            val rest = s.substring(0, rel.range.first) + " " + s.substring(rel.range.last + 1)
            return Parsed(now.timeInMillis + (minutes * 60_000.0).toLong(), "", -1, -1, rest, true)
        }
        var rest = s
        var hh = -1; var mm = 0; var part: String? = null; var ampm: String? = null
        val cm = CLOCK.find(s)
        if (cm != null) {
            part = cm.groupValues[1].ifEmpty { null }
            hh = cm.groupValues[2].toInt(); mm = cm.groupValues[3].ifEmpty { "0" }.toInt()
            val tok = cm.groupValues[4]; ampm = if (tok == "am" || tok == "pm") tok else null
            rest = s.substring(0, cm.range.first) + " " + s.substring(cm.range.last + 1)
        } else {
            val c2 = CLOCK2.find(s)
            if (c2 != null) {
                hh = c2.groupValues[1].toInt(); mm = c2.groupValues[2].toInt(); ampm = c2.groupValues[3].ifEmpty { null }
                rest = s.substring(0, c2.range.first) + " " + s.substring(c2.range.last + 1)
            }
        }
        if (part == null) part = PARTONLY.find(rest)?.groupValues?.get(1)
        rest = PARTONLY.replace(rest, " ")
        var day: String? = null
        DAYW.find(rest)?.let { day = it.groupValues[1]; rest = rest.substring(0, it.range.first) + " " + rest.substring(it.range.last + 1) }
        val dow = WDP.findAll(rest).map { WD[it.groupValues[1]]!! }.toSet()
        rest = WDP.replace(rest, " ")
        var dateDay = -1; var dateMonth = -1
        val d1 = DATE1.find(rest); val d2 = DATE2.find(rest)
        if (d1 != null) { dateDay = d1.groupValues[1].toInt(); rest = rest.substring(0, d1.range.first) + " " + rest.substring(d1.range.last + 1) }
        else if (d2 != null) { dateDay = d2.groupValues[1].toInt(); dateMonth = MONTHS[d2.groupValues[2]] ?: -1; rest = rest.substring(0, d2.range.first) + " " + rest.substring(d2.range.last + 1) }
        val daily = DAILY.containsMatchIn(rest)
        rest = DAILY.replace(rest, " ")
        val har = HAR.containsMatchIn(rest)
        rest = HAR.replace(rest, " ")
        val dayGiven = day != null || dow.isNotEmpty() || dateDay > 0
        if (hh < 0 && !dayGiven) return null
        val cands: List<Int>
        if (hh < 0) { hh = 9; mm = 0; cands = listOf(9) } else cands = hoursFor(hh, part, ampm, dayGiven)
        if (cands.isEmpty() || mm > 59) return null
        val h0 = cands[0]
        val repeat = when {
            daily -> "daily"
            dow.size >= 2 || (dow.size == 1 && har) -> "dow:" + dow.sorted().joinToString(",")
            else -> ""
        }
        val nowMs = now.timeInMillis
        var cand: Calendar? = null
        when {
            day == "kal" || day == "tomorrow" -> cand = atFor(plusDays(now, 1), h0, mm)
            day == "parso" -> cand = atFor(plusDays(now, 2), h0, mm)
            dateDay > 0 -> {
                val c = atFor(now, h0, mm)
                if (dateMonth > 0) c.set(Calendar.MONTH, dateMonth - 1)
                c.set(Calendar.DAY_OF_MONTH, dateDay)
                if (c.get(Calendar.DAY_OF_MONTH) != dateDay) return null
                if (c.timeInMillis <= nowMs) { if (dateMonth > 0) c.add(Calendar.YEAR, 1) else c.add(Calendar.MONTH, 1) }
                cand = c
            }
            dow.isNotEmpty() -> {
                for (k in 0..7) {
                    val d = atFor(plusDays(now, k), h0, mm)
                    if (d.get(Calendar.DAY_OF_WEEK) in dow && d.timeInMillis > nowMs) { cand = d; break }
                }
            }
            else -> {
                val opts = cands.map { h -> atFor(now, h, mm).also { if (it.timeInMillis <= nowMs) it.add(Calendar.DAY_OF_YEAR, 1) } }
                cand = opts.minByOrNull { it.timeInMillis }
            }
        }
        val c = cand ?: return null
        return Parsed(c.timeInMillis, repeat, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), rest, false)
    }

    // ---------- storage ----------
    private fun sp(c: Context) = c.getSharedPreferences("reminders", 0)

    fun all(c: Context): List<Rem> {
        val a = try { JSONArray(sp(c).getString("list", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Rem(it.optLong("id"), it.optLong("at"), it.optString("kind"), it.optString("text"), it.optString("repeat"), it.optInt("h", -1), it.optInt("m", -1))
        }
    }

    private fun saveAll(c: Context, list: List<Rem>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("at", it.at).put("kind", it.kind).put("text", it.text).put("repeat", it.repeat).put("h", it.hour).put("m", it.minute)) }
        sp(c).edit().putString("list", a.toString()).apply()
    }

    private fun pi(c: Context, id: Long): PendingIntent {
        val i = Intent(c, ReminderReceiver::class.java).setAction("jarvis.reminder").putExtra("id", id)
        return PendingIntent.getBroadcast(c, (id % 1_000_000_000L).toInt(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Returns true if the alarm is exact. */
    fun schedule(c: Context, r: Rem): Boolean {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi(c, r.id))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi(c, r.id))
        return exact
    }

    private fun cancel(c: Context, id: Long) { (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi(c, id)) }

    fun remove(c: Context, id: Long) { cancel(c, id); saveAll(c, all(c).filter { it.id != id }) }

    private fun replace(c: Context, r: Rem) { saveAll(c, all(c).filter { it.id != r.id } + r) }

    fun rescheduleAll(c: Context) {
        val now = System.currentTimeMillis()
        for (r in all(c)) {
            if (r.at > now) { schedule(c, r); continue }
            if (r.repeat.isNotEmpty()) { val n = Rem(r.id, nextAfter(r.repeat, r.hour, r.minute, now), r.kind, r.text, r.repeat, r.hour, r.minute); replace(c, n); schedule(c, n) }
            else { remove(c, r.id); notify(c, "Ye reminder phone band hone ki wajah se samay par nahi ho paya: " + (if (r.kind == "cmd") r.text else r.text.ifBlank { "time batana" })) }
        }
    }

    // ---------- create from a spoken sentence ----------
    private val INTENT = Regex("""yaad|remind|batana|bata|bol|call|message|msg|sms|whatsapp|bhej|send|screenshot|open|khol|jana|jaana|uthna|sona|khana|padhna|meeting|status|check|alert|dawai|pani""")
    private val INTENT2 = Regex("""\b(turn|switch|enable|disable|torch|flashlight|wifi|wi fi|bluetooth|hotspot|volume|brightness|play|song|music|video|youtube|camera|record|lock|unlock|silent|mute|vibrate|airplane|location|nfc|start|stop|launch|skip|pause|resume|chalu|chalao|chala|lana|lena|aana|milna|dena|jao|karna|kar dena|on|off|open|call|dial|message|text|share|upload|download|shutdown|restart|connect|disconnect|battery saver|dark mode|rotate|screenshot|reminder)\b""")
    private val CMD = Regex("""\b(call|dial|message|msg|sms|whatsapp|bhej|bhejna|send|screenshot|open|khol|kholo|play|chalao|band|chalu|volume|brightness|status|check|torch|wifi|bluetooth|net|data|hotspot|turn|switch|enable|disable|flashlight|on|off|unlock|lock|mute|silent|vibrate|camera|record|video|youtube|music|song|airplane|location|nfc|skip|pause|resume|chala|launch|start|stop|jao|dial|text|share|upload|download|connect|disconnect|rotate)\b""")

    private fun cleanText(s: String, forCmd: Boolean): String {
        var x = s
        x = Regex("""\b(mujhe|mujhko|mereko|meko)\b""").replace(x, " ")
        x = Regex("""\byaad\s*(?:dila\s+dena|dila\s+do|dilana|dilao|dilado|dila|rakhna)\b""").replace(x, " ")
        x = Regex("""\bremind(?:er)?(?:\s+me)?(?:\s+to)?\b""").replace(x, " ")
        x = Regex("""\b(?:y+a{0,3}d|yd)\s*(?:dila\w*|dil\w+|rakh\w*|kara\w*|karwa\w*)(?:\s+(?:ki|ke|ko|ka|ke liye|ki ye))?\b""").replace(x, " ")
        x = Regex("""\b(?:remember|dont forget|don't forget|alert me|notify me|tell me)(?:\s+(?:to|that))?\b""").replace(x, " ")
        x = Regex("""\b(?:batana|bata\s+dena|bata\s+do|bolna|bol\s+dena)\b""").replace(x, " ")
        var toks = x.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val trim = setOf("ko", "ki", "ke", "ye", "yeh", "ka", "par", "pe", "ek", "baat", "ke", "liye", "ya", "aur", "to", "me", "mein", "at", "by", "on at")
        while (toks.isNotEmpty() && toks.first() in trim) toks = toks.drop(1)
        while (toks.isNotEmpty() && toks.last() in trim) toks = toks.dropLast(1)
        return toks.joinToString(" ")
    }

    private fun whenText(p: Parsed, nowMs: Long): String {
        val f = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
        val full = java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.US)
        val at = java.util.Date(p.at)
        return when {
            p.repeat == "daily" -> "har roz " + f.format(at)
            p.repeat.startsWith("dow:") -> "har hafte (" + p.repeat.removePrefix("dow:").split(",").joinToString("/") { listOf("", "Ravi", "Som", "Mangal", "Budh", "Guru", "Shukra", "Shani")[it.toInt()] } + ") " + f.format(at)
            p.relative -> { val mins = ((p.at - nowMs) / 60_000.0); (if (mins < 1.0) "${((p.at - nowMs) / 1000)} second" else if (mins < 120.0) "${Math.round(mins)} minute" else String.format(java.util.Locale.US, "%.1f ghante", mins / 60)) + " baad (" + f.format(at) + ")" }
            else -> full.format(at)
        }
    }

    /** Returns Jarvis' reply if the sentence is a reminder/scheduled command (or a reminder-list request); otherwise null. */
    fun tryHandle(raw: String): String? {
        val c = JarvisApp.app
        val low = raw.lowercase()
        if (Regex("""alarm|timer|अलार्म|टाइमर""").containsMatchIn(low)) return null
        if (Regex("""(reminder|reminders|रिमाइंडर).*(hata|delete|cancel|clear|band|हटा)|(saare|sab|all) (reminder|reminders)""").containsMatchIn(low) && Regex("""hata|delete|cancel|clear|हटा""").containsMatchIn(low)) {
            val n = all(c).size; all(c).forEach { cancel(c, it.id) }; saveAll(c, emptyList())
            return if (n == 0) "Koi reminder saved nahi tha." else "$n reminder hata diye."
        }
        if (Regex("""(reminder|reminders|रिमाइंडर)""").containsMatchIn(low) && Regex("""batao|dikhao|list|kitne|kaun|कौन|बताओ|दिखाओ""").containsMatchIn(low)) {
            val l = all(c).sortedBy { it.at }
            if (l.isEmpty()) return "Abhi koi reminder saved nahi hai."
            val f = java.text.SimpleDateFormat("EEE d MMM, h:mm a", java.util.Locale.US)
            return "Aapke ${l.size} reminder hain: " + l.take(6).joinToString(". ") { f.format(java.util.Date(it.at)) + " - " + (if (it.kind == "time") "time batana" else it.text) + (if (it.repeat.isNotEmpty()) " (repeat)" else "") }
        }
        val t = Instant.normalized(raw)
        if (Regex("""\b(kitne baje|kya baje|abhi time|time kya hai|samay kya hai)\b""").containsMatchIn(t)) return null
        val now = Calendar.getInstance()
        val p = parse(t, now) ?: return null
        if (!p.relative && !INTENT.containsMatchIn(p.rest) && !INTENT2.containsMatchIn(p.rest)) return null
        val rest0 = p.rest.replace(Regex("\\s+"), " ").trim()
        val explicit = Regex("""\b(?:y+a{0,3}d|yd)\s*(?:dila|dil|rakh)|remind|reminder|remember""").containsMatchIn(rest0)
        val timeQ = Regex("""\b(time|samay)\b""").containsMatchIn(rest0) && Regex("""\b(kya|bata|bol)""").containsMatchIn(rest0) && !rest0.contains("status")
        val kind = when { explicit -> "remind"; timeQ -> "time"; CMD.containsMatchIn(rest0) -> "cmd"; else -> "remind" }
        val text = if (kind == "time") "" else cleanText(rest0, kind == "cmd")
        if (kind != "time" && text.isBlank()) return "Kya yaad dilana hai ya kya karna hai? Samay ke saath poora bataiye."
        val r = Rem(System.currentTimeMillis(), p.at, kind, text, p.repeat, p.hour, p.minute)
        saveAll(c, all(c) + r)
        val exact = schedule(c, r)
        val what = when (kind) { "time" -> "samay bataunga"; "cmd" -> "ye kaam karunga: $text"; else -> "yaad dilaunga: $text" }
        var reply = "Theek hai ${Prefs.userName}, " + whenText(p, now.timeInMillis) + " $what."
        if (!exact) {
            reply += " Exact time ke liye Settings mein 'Alarms & reminders' permission Jarvis ko dijiye; abhi kuch minute ka farak ho sakta hai."
            try { if (Build.VERSION.SDK_INT >= 31) Device.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + c.packageName))) } catch (_: Exception) { }
        }
        return reply
    }

    // ---------- firing ----------
    private fun notify(c: Context, msg: String) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("jarvis_reminders", "Jarvis reminders", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = android.app.Notification.Builder(c, "jarvis_reminders").setSmallIcon(R.drawable.ic_reactor).setContentTitle("Jarvis").setContentText(msg)
                .setStyle(android.app.Notification.BigTextStyle().bigText(msg)).setContentIntent(open).setAutoCancel(true).build()
            nm.notify((System.currentTimeMillis() % 100000).toInt() + 10, n)
        } catch (_: Exception) { }
    }

    fun fire(c: Context, id: Long) {
        val r = all(c).firstOrNull { it.id == id } ?: return
        if (r.repeat.isNotEmpty()) {
            val n = Rem(r.id, nextAfter(r.repeat, r.hour, r.minute, System.currentTimeMillis() + 1000), r.kind, r.text, r.repeat, r.hour, r.minute)
            replace(c, n); schedule(c, n)
        } else remove(c, r.id)
        if (!JarvisService.running) { try { JarvisService.start(c) } catch (_: Exception) { } }
        val who = Prefs.userName
        val msg = when (r.kind) {
            "time" -> "$who, aapne samay poochne ko kaha tha. " + Device.clock()
            "cmd" -> {
                val latch = CountDownLatch(1); var reply = "Jawab nahi aaya."
                try { Brain.handle(r.text) { x -> reply = x; latch.countDown() } } catch (_: Exception) { latch.countDown() }
                latch.await(90, TimeUnit.SECONDS)
                "$who, aapne kaha tha: ${r.text}. Maine ye kiya: $reply"
            }
            else -> "$who, aapko yaad dilana tha: ${r.text}."
        }
        notify(c, msg)
        Bus.say("Jarvis", msg)
        Speaker.init(c)
        val done = CountDownLatch(1)
        Speaker.say(msg) { done.countDown() }
        done.await(45, TimeUnit.SECONDS)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getLongExtra("id", -1L)
        if (id < 0) return
        val wl = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:reminder")
        wl.acquire(150_000L)
        val pending = goAsync()
        Thread {
            try { Reminders.fire(c.applicationContext, id) } catch (_: Exception) { }
            finally { try { pending.finish() } catch (_: Exception) { }; if (wl.isHeld) wl.release() }
        }.start()
    }
}
