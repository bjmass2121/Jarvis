package com.bhupendra.jarvis

/** Understands a phone setting command in any language: the sentence is sent to the AI, which answers with one setting and one state. */
object NluAI {
    private val KEYS = setOf("wifi", "bluetooth", "hotspot", "data_saver", "mobile_data", "airplane", "location", "nfc", "battery_saver", "dark_mode", "night_light", "auto_rotate")
    private val STATES = setOf("on", "off")

    /** "wifi off", "data_saver on" or "ringer: vibrate" in any language. null when it is not a settings command. */
    fun settings(text: String): Pair<String, String>? {
        val out = try {
            AiChatEngine.quick(
                "Vaakya: \"$text\"\n" +
                    "Agar ye phone ki koi setting badalne ka command hai to sirf ek line likho: KEY STATE\n" +
                    "KEY inme se ek ho: " + KEYS.joinToString(", ") + ", ringer\n" +
                    "STATE: on ya off. Sirf ringer ke liye STATE: vibrate, ring ya silent.\n" +
                    "Agar command nahi hai to sirf NONE likho. Kuch aur mat likho, koi vaakhya nahi.",
                "Tum ek command mapper ho. Sirf ek line, do shabd. Koi safai nahi."
            )
        } catch (e: Exception) { return null }
        val parts = out.trim().lowercase().replace(Regex("[^a-z_ ]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val key = parts[0]
        val state = parts[1]
        if (key == "ringer") return if (state in setOf("vibrate", "ring", "silent")) "ringer" to state else null
        if (key in KEYS && state in STATES) return key to state
        return null
    }
}
