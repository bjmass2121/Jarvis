package com.bhupendra.jarvis

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Keeps the last few notifications in memory only (never sent to the cloud) so Jarvis can read them out and reply. */
object Notes {
    class Note(val app: String, val title: String, val text: String, val time: Long, val reply: Notification.Action?, val actions: List<Notification.Action> = emptyList(), val pkg: String = "")
    private val items = ArrayList<Note>()
    @Volatile private var pending: Pair<Note, String>? = null
    @Volatile private var pendingAt = 0L

    val enabled get() = JarvisNotifications.instance != null

    private val watch = Regex("""^(?:jab )?(.+?)\s+(?:ka|ki|ke)\s+(message|msg|notification|otp)\s+(?:jab )?(?:aaye|aye|aayega|aaya)\s+(?:to |tab )?(?:batana|bata dena|bata do|bol dena)$""", RegexOption.IGNORE_CASE)
    private val lastQuery = Regex("""(?:\b(?:last|latest|aakhiri|akhiri|pichla|pichhla)\b.*\b(?:message|msg|notification)\b|mera (?:message|msg) nahi.*(?:kisi app|dusre app)|\b(?:message|msg|notification)\b.*\b(?:kab|when)\b)""", RegexOption.IGNORE_CASE)
    private data class Alert(val target: String, val kind: String, val since: Long)
    private val alerts = mutableListOf<Alert>()
    fun notificationCommand(raw: String): String? {
        val q = raw.trim().trimEnd('.', '?', '!', '।').replace(Regex("""(?i)^jarvis[, ]+"""), "").replace(Regex("""\s+"""), " ")
        val m = watch.matchEntire(q)
        if (m != null) {
            if (!enabled) return accessHelp()
            val target = m.groupValues[1].trim()
            val kind = m.groupValues[2].lowercase().let { if (it == "msg") "message" else it }
            synchronized(alerts) {
                alerts.removeAll { it.target.equals(target, true) && it.kind == kind }
                alerts.add(Alert(target, kind, System.currentTimeMillis()))
                if (alerts.size > 20) alerts.removeAt(0)
            }
            return "$target ka $kind aayega to bataunga."
        }
        if (q.length > 130 || !lastQuery.containsMatchIn(q)) return null
        if (!enabled) return accessHelp()
        val n = snapshot().maxByOrNull { it.time } ?: return "Jarvis ke paas abhi kisi app ka notification record nahi hai."
        val time = java.text.SimpleDateFormat("dd MMM, h:mm a", java.util.Locale.ENGLISH).format(java.util.Date(n.time))
        return "Aakhiri record ${n.app} se $time par aaya tha."
    }

    fun checkAlerts(n: Note) {
        val plain = n.text.lowercase()
        val otp = Regex("""\b(otp|verification code|one.time password|login code)\b""").containsMatchIn(plain)
        val hit = synchronized(alerts) {
            val matched = alerts.filter { a ->
                n.time >= a.since && (n.title.equals(a.target, true) || n.app.equals(a.target, true) || n.pkg.equals(a.target, true)) &&
                    when (a.kind) { "otp" -> otp; "message" -> n.reply != null && !otp; else -> true }
            }
            alerts.removeAll(matched.toSet())
            matched.firstOrNull()
        } ?: return
        val text = "${hit.target} ka ${hit.kind} aaya hai, ${n.app} par."
        JarvisApp.main.post { Bus.say("Jarvis", text); Speaker.say(text) }
    }

    fun snapshot(): List<Note> = synchronized(items) { items.toList() }

    fun add(n: Note) = synchronized(items) {
        items.removeAll { it.title == n.title && it.app == n.app }
        items += n
        while (items.size > 25) items.removeAt(0)
    }

    private fun accessHelp(): String {
        Device.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        return "Notification access allow nahi hai. Jarvis ko chalu kar dijiye, phir dobara boliye."
    }

    fun readOut(): String {
        if (!enabled) return accessHelp()
        val list = synchronized(items) { items.takeLast(4).reversed() }
        if (list.isEmpty()) return "Koi naya message nahi hai."
        return list.joinToString(" ") { "${it.app}, ${it.title}: ${it.text.take(90)}." } + " Jawab dena ho to 'reply' ke baad message boliye."
    }

    fun stageReply(text: String): String {
        if (!enabled) return accessHelp()
        val n = synchronized(items) { items.lastOrNull { it.reply != null } } ?: return "Reply wala koi notification nahi mila."
        pending = n to text; pendingAt = System.currentTimeMillis()
        return "${n.title} ko ${n.app} par '$text' bhejun?"
    }

    fun hasPending() = pending != null && System.currentTimeMillis() - pendingAt < 90_000

    fun cancel(): String { pending = null; return "Theek hai, nahi bheja." }

    fun confirm(): String {
        val p = pending ?: return "Bhejne ke liye kuch nahi hai."
        pending = null
        val act = p.first.reply ?: return "Reply nahi ja paya."
        val ri = act.remoteInputs ?: return "Reply nahi ja paya."
        return try {
            val b = Bundle(); ri.forEach { b.putCharSequence(it.resultKey, p.second) }
            val i = Intent(); RemoteInput.addResultsToIntent(ri, i, b)
            act.actionIntent.send(JarvisApp.app, 0, i)
            "Bhej diya."
        } catch (e: Exception) { "Reply nahi ja paya." }
    }
}

class JarvisNotifications : NotificationListenerService() {
    companion object { @Volatile var instance: JarvisNotifications? = null }

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { instance = null }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            val n = sbn.notification
            if (sbn.packageName == packageName || sbn.isOngoing || (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
            val ex = n.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (title.isBlank() && text.isBlank()) return
            val pm = packageManager
            val app = try { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Exception) { sbn.packageName }
            val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true }
            val note = Notes.Note(app, title, text, sbn.postTime, reply, (n.actions?.toList() ?: emptyList()), sbn.packageName)
            Notes.add(note)
            Notes.checkAlerts(note)
            Assist3.scan(note)
        } catch (_: Exception) {}
    }
}
