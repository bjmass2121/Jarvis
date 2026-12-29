package com.bhupendra.jarvis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Call history questions, words Jarvis learns from the user, and warnings for suspicious notifications. */
object Assist3 {
    private val sp get() = JarvisApp.app.getSharedPreferences("jarvis_learn", 0)

    // ---------- words the user teaches ("WhatsApp ko watsapp bhi bolte hain") ----------
    fun applyAliases(text: String): String {
        var s = text
        for ((k, v) in sp.all) {
            if (!k.startsWith("alias:")) continue
            val to = v as? String ?: continue
            val from = k.removePrefix("alias:")
            if (from.isBlank() || to.isBlank()) continue
            s = Regex("(?i)(?<![\\p{L}\\p{M}])" + Regex.escape(from) + "(?![\\p{L}\\p{M}])").replace(s, java.util.regex.Matcher.quoteReplacement(to))
        }
        return s
    }

    private fun learn(t: String): String? {
        val m = Regex("""^(.+?)\s+ko\s+(.+?)\s+(?:bhi\s+)?(?:bolte hain|bolte h|kehte hain|kehte h|bol sakte ho|bolenge|samjho|samajhna)$""").find(t) ?: return null
        val target = m.groupValues[1].trim(); val alias = m.groupValues[2].trim()
        if (target.isEmpty() || alias.isEmpty() || target == alias || alias.length > 40 || target.length > 60) return null
        sp.edit().putString("alias:$alias", target).apply()
        return "Samajh gaya. '$alias' ka matlab '$target'."
    }

    // ---------- call history ----------
    private fun when_(ms: Long): String {
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        val tm = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date(ms))
        val sameDay = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
        now.add(Calendar.DAY_OF_YEAR, -1)
        val yest = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
        return when { sameDay -> "aaj $tm"; yest -> "kal $tm"; else -> SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(ms)) }
    }

    private class Call(val who: String, val type: Int, val at: Long, val sec: Long)

    private fun recentCalls(max: Int): List<Call>? {
        val ctx = JarvisApp.app
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return null
        val out = ArrayList<Call>()
        try {
            ctx.contentResolver.query(CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                null, null, CallLog.Calls.DATE + " DESC")?.use { c ->
                while (c.moveToNext() && out.size < max) {
                    val num = c.getString(0).orEmpty(); val name = c.getString(1).orEmpty()
                    out.add(Call(name.ifBlank { num.ifBlank { "unknown number" } }, c.getInt(2), c.getLong(3), c.getLong(4)))
                }
            }
        } catch (_: Exception) { }
        return out
    }

    private fun typeWord(t: Int) = when (t) {
        CallLog.Calls.INCOMING_TYPE -> "aaya (receive hua)"
        CallLog.Calls.OUTGOING_TYPE -> "aapne kiya"
        CallLog.Calls.MISSED_TYPE -> "missed call"
        CallLog.Calls.REJECTED_TYPE -> "aapne reject kiya"
        CallLog.Calls.BLOCKED_TYPE -> "block hua"
        else -> "call"
    }

    private fun callAnswer(t: String): String {
        val calls = recentCalls(60)
        if (calls == null) {
            Device.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + JarvisApp.app.packageName)))
            return "Call log ki permission chahiye. Permissions mein 'Call logs' allow kijiye."
        }
        if (calls.isEmpty()) return "Call history mein koi call nahi mili."
        val missedAsk = Regex("""\b(missed|miss)\b""").containsMatchIn(t)
        if (missedAsk) {
            val day = System.currentTimeMillis() - 24 * 3600_000L
            val missed = calls.filter { it.type == CallLog.Calls.MISSED_TYPE }
            if (missed.isEmpty()) return "Koi missed call nahi hai."
            if (Regex("""\bkitne\b""").containsMatchIn(t)) return "Pichhle 24 ghante mein ${missed.count { it.at >= day }} missed call hain. Aakhiri ${missed.first().who} ka tha, ${when_(missed.first().at)}."
            return missed.take(3).joinToString(" ") { "${it.who}, ${when_(it.at)}." }
        }
        val pool = if (Regex("""\b(aaya|aayi|aaye|incoming|kisne|kiska)\b""").containsMatchIn(t) && !Regex("""\b(kiya|kiye|lagaya|outgoing|dial)\b""").containsMatchIn(t))
            calls.filter { it.type == CallLog.Calls.INCOMING_TYPE || it.type == CallLog.Calls.MISSED_TYPE || it.type == CallLog.Calls.REJECTED_TYPE }.ifEmpty { calls } else calls
        val c = pool.first()
        val dur = if (c.type == CallLog.Calls.INCOMING_TYPE || c.type == CallLog.Calls.OUTGOING_TYPE) ", ${c.sec / 60} minute ${c.sec % 60} second baat hui" else ""
        return "Aakhiri call ${c.who} ka tha, ${when_(c.at)}, ${typeWord(c.type)}$dur."
    }

    // ---------- suspicious notification warnings ----------
    private var lastWarn = 0L
    var warnEnabled: Boolean
        get() = sp.getBoolean("suspicious_alert", true)
        set(v) { sp.edit().putBoolean("suspicious_alert", v).apply() }

    private val urlRx = Regex("""(?i)(https?://|www\.|bit\.ly|tinyurl|t\.co/|cutt\.ly|\b[a-z0-9-]+\.(xyz|top|cc|icu|click|shop|vip|buzz)\b)""")
    private val apkRx = Regex("""(?i)\.apk\b|install (this )?app|download (this )?app""")
    private val askSecretRx = Regex("""(?i)(share|send|give|batao|bata do|dedo|de do|bhejo|bhej do).{0,20}(otp|pin|cvv|password)|(otp|pin|cvv|password).{0,20}(share|send|batao|bhejo)""")
    private val scamWords = Regex("""(?i)\b(kyc|lottery|jackpot|prize|congratulations?|refund|urgent|immediately|turant|claim|gift|reward|loan approved|electricity (bill )?(will be )?disconnect|aadhaar update|pan update|digital arrest|cbi|customs|parcel (is )?held|courier|work from home|part[- ]time job|guaranteed (return|profit)|crypto|account (will be )?(blocked|suspended|freeze|frozen|band)|sim (will be )?(blocked|deactivated))\b""")
    private val safeOtp = Regex("""(?i)do not share|don't share|never share|kisi se share na|kisi ko na batayein|valid for""")

    fun scan(n: Notes.Note) {
        if (!warnEnabled) return
        val body = n.title + " " + n.text
        if (safeOtp.containsMatchIn(body) && !urlRx.containsMatchIn(body)) return
        var score = 0
        val why = ArrayList<String>()
        if (apkRx.containsMatchIn(body)) { score += 3; why.add("app install karne ko keh raha hai") }
        if (urlRx.containsMatchIn(body)) { score += 2; why.add("isme link hai") }
        if (askSecretRx.containsMatchIn(body)) { score += 3; why.add("OTP ya PIN maang raha hai") }
        val kw = scamWords.findAll(body).map { it.value.lowercase() }.distinct().toList()
        if (kw.isNotEmpty()) { score += minOf(kw.size, 3); why.add("'" + kw.first() + "' jaisi dhokhe wali baatein hain") }
        if (score < 4) return
        val now = System.currentTimeMillis()
        if (now - lastWarn < 20_000L) return
        lastWarn = now
        val text = "Savdhan Big Boss! ${n.app} par ${n.title.ifBlank { "kisi" }} ka message suspicious lag raha hai: ${why.joinToString(", ")}. Link na kholiye aur OTP ya PIN mat dijiye."
        JarvisApp.main.post { Bus.say("Jarvis", text); Speaker.say(text) }
    }

    fun route(t: String, raw: String): String? {
        val words = t.split(" ").size
        if (Regex("""^(?:suspicious|fraud|scam) (?:alert|warning|alerts) (on|off|chalu|band)(?: karo| kar do)?$""").find(t)?.let { m -> warnEnabled = m.groupValues[1] == "on" || m.groupValues[1] == "chalu"; true } == true)
            return if (warnEnabled) "Suspicious message alert chalu." else "Suspicious message alert band."
        learn(t)?.let { return it }
        if (words <= 10 && Regex("""\b(call|calls)\b""").containsMatchIn(t) && Regex("""kiska|kiski|kisne|kaun|who|last|aakhiri|akhiri|pichla|pichhla|missed|miss|kitne|recent|latest""").containsMatchIn(t) &&
            !Regex("""karo|kar do|kar de|laga|lagao|dial|make|record|end|cut|band|reject|answer|utha|receive|forward|block|schedule""").containsMatchIn(t)) return callAnswer(t)
        return null
    }
}
