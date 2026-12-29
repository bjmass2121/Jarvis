package com.bhupendra.jarvis

/**
 * Any language: Jarvis understands what is said in other languages and scripts (Bengali, Tamil, Urdu, Gujarati, Punjabi, Arabic ...).
 * The sentence is first turned into simple Hinglish by one short AI call, then the normal commands, reminders and searches work on it.
 */
object ForeignText {
    private fun foreign(s: String): Boolean = s.any { ch ->
        ch.isLetter() && !(ch in 'a'..'z' || ch in 'A'..'Z' || ch in '\u0900'..'\u097F' || ch.code < 0x250)
    }

    /** The sentence in Hinglish / simple English when it is in another script; unchanged otherwise or when no AI is reachable. */
    fun toHinglish(s: String): String {
        if (!foreign(s)) return s
        return try {
            val out = AiChatEngine.quick("Vaakya: " + s.take(600) + "\n\nHinglish:", "Is vaakya ko Roman letters mein Hinglish (ya simple English) mein badlo. Matlab bilkul wahi rakho. Logon ke naam, app ke naam, gaane ke naam, number aur samay jaise ke taise (Roman letters mein) likho. Sirf badla hua vaakya likho, kuch aur nahi.").trim().trim('"')
            if (out.isNotBlank() && out.length < s.length * 4 + 80) out else s
        } catch (_: Exception) { s }
    }

    /** Other spellings of a name (Roman and Hindi) so a contact saved in any script can be found. */
    fun nameVariants(name: String): List<String> {
        if (name.length < 2) return emptyList()
        return try {
            val out = AiChatEngine.quick("Naam: " + name.take(80), "Is naam ko teen tarah se likho, ek line mein, '|' se alag: Roman (English) spelling | Devanagari (Hindi) spelling | ek aur aam Roman spelling. Sirf wahi line likho.")
            out.split('|').map { it.trim().trim('"', '.') }.filter { it.length >= 2 && !it.equals(name, true) }.distinct().take(3)
        } catch (_: Exception) { emptyList() }
    }
}
