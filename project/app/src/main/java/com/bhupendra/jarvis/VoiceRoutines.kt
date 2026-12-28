package com.bhupendra.jarvis

import org.json.JSONArray
import org.json.JSONObject

data class VoiceRoutine(val name: String, val steps: List<String>)

object VoiceRoutineStore {
    private const val MAX_ROUTINES = 8
    private const val MAX_STEPS = 5

    fun all(): List<VoiceRoutine> {
        val saved = JSONArray(Prefs.voiceRoutines)
        return (0 until saved.length()).mapNotNull { index ->
            val item = saved.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name").trim()
            val steps = item.optJSONArray("steps") ?: return@mapNotNull null
            val commands = (0 until steps.length()).map { steps.optString(it).trim() }.filter { it.isNotEmpty() }
            if (name.isBlank() || commands.isEmpty()) null else VoiceRoutine(name, commands)
        }
    }

    fun save(nameInput: String, commandInput: String): String? {
        val name = nameInput.trim().replace(Regex("\\s+"), " ")
        if (name.length !in 2..24 || !name.matches(Regex("[\\p{L}\\p{M}\\p{N} ]+")))
            return "Routine name 2-24 letters/numbers ka hona chahiye."
        val steps = commandInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (steps.isEmpty() || steps.size > MAX_STEPS) return "1 se 5 commands, har line par ek, dijiye."
        val unsafe = steps.firstOrNull { !isSafeStep(it) }
        if (unsafe != null) return "Ye local safe command nahi hai: \"$unsafe\". Neeche diye gaye supported commands hi use karein."

        val routines = all().toMutableList()
        val key = Instant.normalized(name)
        val existing = routines.indexOfFirst { Instant.normalized(it.name) == key }
        if (existing < 0 && routines.size >= MAX_ROUTINES) return "Maximum 8 routines save ho sakti hain."
        val routine = VoiceRoutine(name, steps)
        if (existing >= 0) routines[existing] = routine else routines += routine

        val json = JSONArray()
        routines.forEach { item ->
            json.put(JSONObject().put("name", item.name).put("steps", JSONArray(item.steps)))
        }
        Prefs.voiceRoutines = json.toString()
        return null
    }

    fun delete(name: String) {
        val key = Instant.normalized(name)
        val remaining = all().filterNot { Instant.normalized(it.name) == key }
        val json = JSONArray()
        remaining.forEach { item -> json.put(JSONObject().put("name", item.name).put("steps", JSONArray(item.steps))) }
        Prefs.voiceRoutines = json.toString()
    }

    fun execute(raw: String, shouldContinue: () -> Boolean): String? {
        val invocation = Instant.normalized(raw)
            .replace(Regex("^(?:(?:hey )?jarvis|big boss)\\s+"), "")
            .removePrefix("please ")
            .trim()
        val name = Regex("^(?:run|start|execute) routine (.+)$").matchEntire(invocation)?.groupValues?.get(1)
            ?: Regex("^routine (.+) chalao$").matchEntire(invocation)?.groupValues?.get(1)
            ?: return null
        val key = Instant.normalized(name)
        val routine = all().firstOrNull { Instant.normalized(it.name) == key }
            ?: return "Routine $name nahi mili. Setup mein pehle ise save kijiye."
        if (routine.steps.size !in 1..MAX_STEPS) return "Routine ${routine.name} mein steps ki sankhya galat hai; Setup mein ise dobara save kijiye."

        for ((index, step) in routine.steps.withIndex()) {
            if (!shouldContinue()) return "Routine ${routine.name} rok di gayi."
            val command = safeCommand(step)
                ?: return "Routine ${routine.name} ruki: step ${index + 1} ab supported safe command nahi hai."
            val reply = try { Instant.handle(command) } catch (e: Exception) {
                return "Routine ${routine.name} step ${index + 1} par ruki: ${e.message?.take(100) ?: "command error"}."
            }
            if (reply == null || Instant.leftover != null || failed(reply))
                return "Routine ${routine.name} step ${index + 1} par ruki: ${reply ?: "command nahi chali"}."
            if (index + 1 < routine.steps.size) android.os.SystemClock.sleep(250)
        }
        return "Routine ${routine.name} poori ho gayi."
    }

    private fun failed(reply: String) = Regex("(?i)nahi|nahin|permission|error|could not|failed|not found|unavailable").containsMatchIn(reply)

    private fun isSafeStep(raw: String) = safeCommand(raw) != null

    private fun safeCommand(raw: String): String? {
        if (raw.length !in 3..80) return null
        var expanded = raw
        repeat(8) {
            val next = Assist3.applyAliases(expanded)
            if (next == expanded) return expanded.takeIf(::matchesSafeCommand)
            expanded = next
        }
        return null
    }

    private fun matchesSafeCommand(raw: String): Boolean {
        val text = Instant.normalized(raw).trim()
        val toggle = Regex("^(?:(?:turn|switch) )?(?:wifi|wi-fi|bluetooth|hotspot|location|gps|airplane(?: mode)?|flight mode|nfc|battery saver|dark mode|night light|auto rotate) (?:on|off|enable|disable)$")
        if (toggle.matches(text)) return true
        if (Regex("^(?:torch|flashlight) (?:on|off)$").matches(text)) return true
        if (Regex("^(?:do not disturb|dnd) (?:on|off)$").matches(text)) return true
        if (Regex("^(?:silent|vibrate|ringer silent|normal mode)$").matches(text)) return true
        val volume = Regex("^volume (?:media |ring |alarm |call )?(?:up|down|mute|max|full|(\\d{1,3})(?: percent|%)?)$").matchEntire(text)
        if (volume != null) return volume.groupValues[1].isEmpty() || volume.groupValues[1].toInt() in 0..100
        val brightness = Regex("^brightness (?:auto|(\\d{1,3})(?: percent|%)?)$").matchEntire(text)
        if (brightness != null) return brightness.groupValues[1].isEmpty() || brightness.groupValues[1].toInt() in 1..100
        if (Regex("^(?:play|resume|pause|next|previous)(?: music| song| track)?$").matches(text)) return true
        if (Regex("^(?:home|go home|back|go back|screenshot|take screenshot|quick settings)$").matches(text)) return true
        if (Regex("^(?:time|date|battery|briefing|phone status|status)$").matches(text)) return true
        val app = Regex("^(?:open|launch|start) ([\\p{L}\\p{M}\\p{N} ._-]{1,40})(?: app)?$").matchEntire(text)
            ?: return false
        return Device.findApp(app.groupValues[1]) != null
    }
}
