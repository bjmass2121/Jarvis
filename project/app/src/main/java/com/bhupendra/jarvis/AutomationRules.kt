package com.bhupendra.jarvis

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

data class AutomationRule(
    val id: Long,
    val name: String,
    val trigger: String,
    val actions: List<String>,
)

object AutomationRules {
    private const val MAX_RULES = 8
    private const val MAX_ACTIONS = 5
    private val triggers = setOf("boot", "charging", "unplugged", "battery_low", "daily")

    private fun sp(c: Context) = c.getSharedPreferences("jarvis_automations", 0)

    fun all(c: Context): List<AutomationRule> {
        val raw = try { JSONArray(sp(c).getString("rules", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until raw.length()).mapNotNull {
            val o = raw.optJSONObject(it) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            val trigger = o.optString("trigger")
            val actions = o.optJSONArray("actions") ?: return@mapNotNull null
            val steps = (0 until actions.length()).map { actions.optString(it).trim() }.filter { it.isNotEmpty() }
            if (name.isBlank() || trigger !in triggers || steps.isEmpty()) null
            else AutomationRule(o.optLong("id"), name, trigger, steps)
        }
    }

    fun save(c: Context, name: String, trigger: String, commandInput: String): String? {
        val cleanName = name.trim().replace(Regex("\\s+"), " ")
        if (cleanName.length !in 2..24 || !cleanName.matches(Regex("[\\p{L}\\p{M}\\p{N} ]+")))
            return "Automation name 2-24 letters/numbers ka hona chahiye."
        if (trigger !in triggers) return "Unsupported automation trigger."

        val actions = commandInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (actions.isEmpty() || actions.size > MAX_ACTIONS)
            return "1 se 5 safe commands dijiye."
        val unsafe = actions.firstOrNull { VoiceRoutineStore.safeCommand(it) == null }
        if (unsafe != null) return "Ye safe automation action nahi hai: \"$unsafe\"."

        val rules = all(c).toMutableList()
        val key = Instant.normalized(cleanName)
        val existing = rules.indexOfFirst { Instant.normalized(it.name) == key }
        if (existing < 0 && rules.size >= MAX_RULES) return "Maximum 8 automations save ho sakti hain."
        val rule = AutomationRule(
            if (existing >= 0) rules[existing].id else System.currentTimeMillis(),
            cleanName,
            trigger,
            actions,
        )
        if (existing >= 0) rules[existing] = rule else rules += rule
        write(c, rules)
        rescheduleTimed(c)
        return null
    }

    fun delete(c: Context, name: String) {
        val key = Instant.normalized(name)
        val current = all(c)
        val removed = current.filter { Instant.normalized(it.name) == key }
        removed.forEach { cancelTimed(c, it.id) }
        val remaining = current.filterNot { Instant.normalized(it.name) == key }
        write(c, remaining)
    }

    private fun write(c: Context, rules: List<AutomationRule>) {
        val a = JSONArray()
        rules.forEach {
            val actions = JSONArray()
            it.actions.forEach { action -> actions.put(action) }
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("trigger", it.trigger).put("actions", actions))
        }
        sp(c).edit().putString("rules", a.toString()).apply()
    }

    fun execute(c: Context, ruleName: String): String? {
        val key = Instant.normalized(ruleName)
        val rule = all(c).firstOrNull { Instant.normalized(it.name) == key } ?: return null
        return executeRule(c, rule)
    }

    private fun executeRule(c: Context, rule: AutomationRule): String {
        for ((index, action) in rule.actions.withIndex()) {
            val safe = VoiceRoutineStore.safeCommand(action) ?: return "${rule.name} ruki: step ${index + 1} ab safe nahi hai."
            val reply = try { Instant.handle(safe) } catch (e: Exception) {
                return "${rule.name} ruki: ${e.message?.take(80) ?: "action error"}"
            }
            if (reply == null || Instant.leftover != null ||
                Regex("nahi|nahin|permission|error|failed|not found", RegexOption.IGNORE_CASE).containsMatchIn(reply))
                return "${rule.name} ruki: ${reply ?: "action nahi chala"}"
            if (index + 1 < rule.actions.size) Thread.sleep(250)
        }
        return "${rule.name} automation poori hui."
    }

    fun tryHandle(c: Context, raw: String): String? {
        val text = Instant.normalized(raw)
            .replace(Regex("^(?:(?:hey )?jarvis|big boss)\\s+"), "")
            .replace(Regex("(?i)^please "), "")
            .trim()
        Regex("^run automation (.+)$").matchEntire(text)?.groupValues?.get(1)?.let { name ->
            val rule = all(c).firstOrNull { Instant.normalized(it.name) == Instant.normalized(name) }
                ?: return "Automation $name nahi mili."
            return executeRule(c, rule)
        }
        if (Regex("^(list|show|batao) automations?$").matches(text)) {
            val rules = all(c)
            return if (rules.isEmpty()) "Abhi koi automation saved nahi hai."
            else "Saved automations: " + rules.joinToString(". ") { "${it.name} (${it.trigger})" }
        }
        return null
    }

    fun handleTrigger(c: Context, trigger: String) {
        all(c).filter { it.trigger == trigger }.forEach { rule ->
            Thread(Runnable { executeRule(c, rule) }, "jarvis-auto-${rule.id}").start()
        }
    }

    private fun timedPending(c: Context, rule: AutomationRule): PendingIntent {
        val i = Intent(c, AutomationReceiver::class.java)
            .setAction("jarvis.automation")
            .putExtra("rule_id", rule.id)
        return PendingIntent.getBroadcast(
            c,
            (rule.id % 1_000_000_000L).toInt(),
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelTimed(c: Context, id: Long) {
        all(c).firstOrNull { it.id == id }?.let {
            (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(timedPending(c, it))
        }
    }

    fun rescheduleTimed(c: Context) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        all(c).filter { it.trigger == "daily" }.forEach { rule ->
            val prefs = c.getSharedPreferences("jarvis_automation_times", 0)
            val h = prefs.getInt("h_${rule.id}", 7)
            val m = prefs.getInt("m_${rule.id}", 0)
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h)
                set(Calendar.MINUTE, m)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, timedPending(c, rule))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.timeInMillis, timedPending(c, rule))
        }
    }

    fun setDailyTime(c: Context, ruleId: Long, hour: Int, minute: Int) {
        c.getSharedPreferences("jarvis_automation_times", 0).edit()
            .putInt("h_$ruleId", hour.coerceIn(0, 23))
            .putInt("m_$ruleId", minute.coerceIn(0, 59))
            .apply()
        rescheduleTimed(c)
    }

    fun getDailyTime(c: Context, ruleId: Long): Pair<Int, Int> {
        val prefs = c.getSharedPreferences("jarvis_automation_times", 0)
        return prefs.getInt("h_$ruleId", 7) to prefs.getInt("m_$ruleId", 0)
    }
}

class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pending = goAsync()
        Thread {
            try {
                val id = i.getLongExtra("rule_id", -1L)
                val app = c.applicationContext
                val rule = AutomationRules.all(app).firstOrNull { it.id == id }
                if (rule != null) AutomationRules.execute(app, rule.name)
                if (rule?.trigger == "daily") AutomationRules.rescheduleTimed(app)
            } catch (_: Exception) { }
            finally { try { pending.finish() } catch (_: Exception) { } }
        }.start()
    }
}

class AutomationBatteryReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        when (i.action) {
            Intent.ACTION_BATTERY_LOW -> AutomationRules.handleTrigger(app, "battery_low")
            Intent.ACTION_POWER_CONNECTED -> AutomationRules.handleTrigger(app, "charging")
            Intent.ACTION_POWER_DISCONNECTED -> AutomationRules.handleTrigger(app, "unplugged")
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Prefs.init(app)
                AutomationRules.rescheduleTimed(app)
                AutomationRules.handleTrigger(app, "boot")
            }
        }
    }
}
