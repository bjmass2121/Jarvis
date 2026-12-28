package com.bhupendra.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class PersonalShortcut(val name: String, val action: String)

object PersonalShortcuts {
    private const val MAX_SHORTCUTS = 12

    private fun sp(c: Context) = c.getSharedPreferences("jarvis_personal_shortcuts", 0)

    fun all(c: Context): List<PersonalShortcut> {
        val raw = try { JSONArray(sp(c).getString("list", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until raw.length()).mapNotNull {
            val o = raw.optJSONObject(it) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            val action = o.optString("action").trim()
            if (name.isBlank() || action.isBlank()) null
            else PersonalShortcut(name, action)
        }
    }

    fun save(c: Context, nameInput: String, actionInput: String): String? {
        val name = nameInput.trim().replace(Regex("\\s+"), " ")
        val action = actionInput.trim()
        if (name.length !in 2..24 || !name.matches(Regex("[\\p{L}\\p{M}\\p{N} ]+")))
            return "Shortcut name 2-24 letters/numbers ka hona chahiye."
        val safe = VoiceRoutineStore.safeCommand(action)
            ?: return "Ye safe local action nahi hai."

        val shortcuts = all(c).toMutableList()
        val key = Instant.normalized(name)
        val existing = shortcuts.indexOfFirst { Instant.normalized(it.name) == key }
        if (existing < 0 && shortcuts.size >= MAX_SHORTCUTS)
            return "Maximum 12 personal shortcuts save ho sakti hain."
        val shortcut = PersonalShortcut(name, safe)
        if (existing >= 0) shortcuts[existing] = shortcut else shortcuts += shortcut
        val a = JSONArray()
        shortcuts.forEach { a.put(JSONObject().put("name", it.name).put("action", it.action)) }
        sp(c).edit().putString("list", a.toString()).apply()
        return null
    }

    fun delete(c: Context, name: String) {
        val key = Instant.normalized(name)
        val remaining = all(c).filterNot { Instant.normalized(it.name) == key }
        val a = JSONArray()
        remaining.forEach { a.put(JSONObject().put("name", it.name).put("action", it.action)) }
        sp(c).edit().putString("list", a.toString()).apply()
    }

    fun tryHandle(c: Context, raw: String): String? {
        val text = Instant.normalized(raw)
            .replace(Regex("^(?:(?:hey )?jarvis|big boss)\\s+"), "")
            .replace(Regex("(?i)^please "), "")
            .trim()
        val name = Regex("^run shortcut (.+)$").matchEntire(text)?.groupValues?.get(1)
            ?: Regex("^shortcut (.+) chalao$").matchEntire(text)?.groupValues?.get(1)
            ?: return if (Regex("^(list|show|batao) shortcuts?$").matches(text)) {
                val shortcuts = all(c)
                if (shortcuts.isEmpty()) "Abhi koi personal shortcut saved nahi hai."
                else "Saved shortcuts: " + shortcuts.joinToString(". ") { "${it.name} -> ${it.action}" }
            } else null
        val shortcut = all(c).firstOrNull { Instant.normalized(it.name) == Instant.normalized(name) }
            ?: return "Shortcut $name nahi mili."
        val reply = try { Instant.handle(shortcut.action) } catch (e: Exception) {
            return "Shortcut ${shortcut.name} nahi chala: ${e.message?.take(80) ?: "action error"}"
        }
        if (reply == null || Instant.leftover != null ||
            Regex("nahi|nahin|permission|error|failed|not found", RegexOption.IGNORE_CASE).containsMatchIn(reply))
            return "Shortcut ${shortcut.name} ruka: ${reply ?: "action nahi chala"}"
        return "Shortcut ${shortcut.name} chal gaya."
    }
}
