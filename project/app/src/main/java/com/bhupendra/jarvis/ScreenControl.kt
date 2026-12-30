package com.bhupendra.jarvis

/**
 * Fast, deterministic commands for the foreground app. Uses Android's Accessibility
 * tree first; no network or model call is made. Only explicit screen-directed commands
 * are handled here so existing device/app command routes keep their precedence.
 */
object ScreenControl {
    sealed class Command {
        object Read : Command()
        object Back : Command()
        object Forward : Command()
        data class Tap(val target: String) : Command()
        data class LongPress(val target: String) : Command()
        data class Toggle(val target: String, val enabled: Boolean) : Command()
        data class Open(val target: String) : Command()
        data class Search(val query: String) : Command()
        data class TapIndex(val index: Int) : Command()
    }

    private fun clean(s: String) = s.lowercase()
        .replace(Regex("[,!?।]+"), " ")
        .replace(Regex("\\s+"), " ").trim()

    /** Pure parser, kept separate so command recognition can be unit-tested without Android. */
    fun parse(raw: String): Command? {
        val t = clean(raw)
        if (t.isEmpty() || t.length > 180) return null
        if (Regex("^(?:read|show|describe|what is on|what's on) (?:the )?screen(?: now)?$|^(?:screen pe|screen par) kya hai$|^screen dikhao$|^screen padho$|^(?:show|list) (?:the )?(?:buttons|controls) on screen$|^screen map$|^screen ke buttons dikhao$").matches(t))
            return Command.Read
        if (Regex("^(?:go )?back$|^(?:peeche|wapas|vapas) jao$|^back karo$").matches(t))
            return Command.Back
        if (Regex("^(?:go )?forward$|^aage jao$|^forward karo$").matches(t))
            return Command.Forward

        Regex("^(?:tap|click|press) (?:item|number|button)? ?#?(\\d+)$").matchEntire(t)?.let {
            val index = it.groupValues[1].toIntOrNull() ?: return null
            if (index in 1..220) return Command.TapIndex(index)
        }
        Regex("^(?:long press|long tap) (?:on )?(.+)$").matchEntire(t)?.let {
            return Command.LongPress(stripTarget(it.groupValues[1]))
        }
        Regex("^(?:tap|click|press|dabao|dabaao) (?:on )?(.+)$").matchEntire(t)?.let {
            return Command.Tap(stripTarget(it.groupValues[1]))
        }
        Regex("^(.+?) (?:par|pe) (?:tap|click|dabao|dabaao)$").matchEntire(t)?.let {
            return Command.Tap(stripTarget(it.groupValues[1]))
        }

        val context = "(?: in this app| in the app| on this screen)?"
        val setForm = Regex("^(?:turn|switch|set) (.+?) (on|off|enabled|disabled)" + context + "$").matchEntire(t)
        val stateFirstForm = Regex("^(?:turn|switch) (on|off|enable|disable) (.+?)" + context + "$").matchEntire(t)
        val setToForm = Regex("^set (.+?) to (on|off|enabled|disabled)" + context + "$").matchEntire(t)
        val simpleForm = Regex("^(enable|disable|on|off) (.+?)" + context + "$").matchEntire(t)
        val target: String?
        val state: String?
        when {
            setForm != null -> {
                target = stripTarget(setForm.groupValues[1])
                state = setForm.groupValues[2]
            }
            stateFirstForm != null -> {
                state = stateFirstForm.groupValues[1]
                target = stripTarget(stateFirstForm.groupValues[2])
            }
            setToForm != null -> {
                target = stripTarget(setToForm.groupValues[1])
                state = setToForm.groupValues[2]
            }
            simpleForm != null -> {
                state = simpleForm.groupValues[1]
                target = stripTarget(simpleForm.groupValues[2])
            }
            else -> {
                target = null
                state = null
            }
        }
        if (!target.isNullOrBlank() && state != null &&
            target !in setOf("wifi", "wi fi", "bluetooth", "mobile data", "hotspot", "torch", "flashlight", "location", "airplane mode"))
            return Command.Toggle(target, state == "on" || state == "enabled" || state == "enable")

        Regex("^(?:search this app for|search here for|search current app for) (.+)$").matchEntire(t)?.let {
            return Command.Search(it.groupValues[1].trim())
        }
        Regex("^(?:open|show|go to|find) (.+?) (?:in this app|in the app|on this screen)$").matchEntire(t)?.let {
            return Command.Open(stripTarget(it.groupValues[1]))
        }
        return null
    }

    private fun stripTarget(s: String): String = s
        .replace(Regex("^(?:the|a|an) "), "")
        .replace(Regex(" (?:button|option|switch|toggle)$"), "")
        .trim()

    /** Fast visible lookup first; only use menu/scroll exploration after the direct attempt misses. */
    private fun clickTarget(acc: JarvisAccessibility, target: String): Boolean {
        if (acc.clickText(target)) return true
        if (acc.clickTextOrOpenMenu(target)) return true
        return acc.clickTextSmart(target)
    }

    fun handle(raw: String, acc: JarvisAccessibility?): String? {
        val command = parse(raw) ?: return null
        if (acc == null) return "Is screen-control command ke liye Setup mein Jarvis Control (Accessibility) on kijiye."
        return when (command) {
            Command.Read -> {
                val screen = acc.readScreen().trim()
                if (screen.isBlank()) "Abhi active app ki screen information nahi mil rahi."
                else "Abhi screen par ye dikh raha hai:\n" + screen.take(7000)
            }
            Command.Back -> if (acc.key("back")) "Back kiya." else "Back action nahi ho paya."
            Command.Forward -> if (acc.clickTextOrOpenMenu("forward") || acc.clickTextOrOpenMenu("next"))
                "Forward action kiya." else null
            is Command.Tap -> if (command.target.isBlank()) null
                else if (clickTarget(acc, command.target)) "'${command.target}' par tap kiya."
                else null
            is Command.LongPress -> if (command.target.isBlank()) null
                else if (acc.longPress(command.target)) "'${command.target}' long-press kiya."
                else null
            is Command.Open -> if (command.target.isBlank()) null
                else if (clickTarget(acc, command.target)) "'${command.target}' khol diya."
                else null
            is Command.TapIndex -> if (acc.clickIndex(command.index)) "Screen ke item ${command.index} par tap kiya." else null
            is Command.Search -> {
                if (command.query.isBlank()) return null
                if (!acc.clickText("search") && !acc.clickText("search box") &&
                    !acc.clickTextOrOpenMenu("search") && !acc.clickTextOrOpenMenu("search box"))
                    return null
                if (!acc.typeText(command.query)) return null
                if (acc.pressEnter()) "Is app mein '${command.query}' search kiya."
                else null
            }
            is Command.Toggle -> {
                var result = acc.flipSwitch(listOf(command.target), command.enabled)
                if (result == 0 && acc.clickTextOrOpenMenu(command.target)) {
                    Thread.sleep(180)
                    result = acc.flipSwitch(listOf(command.target), command.enabled)
                }
                when (result) {
                    1 -> "'${command.target}' ${if (command.enabled) "ON" else "OFF"} kar diya; state verify hui."
                    2 -> "'${command.target}' pehle se ${if (command.enabled) "ON" else "OFF"} hai."
                    -1 -> "'${command.target}' ka switch mila, lekin nayi state verify nahi hui."
                    else -> return null
                }
            }
        }
    }
}
