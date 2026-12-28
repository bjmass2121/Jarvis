package com.bhupendra.jarvis

/** Matches a spoken app name (Devanagari or Latin) with an installed app label by sound, with no internet or AI. */
object Phonetic {
    private val dev = mapOf(
        'क' to 'k', 'ख' to 'k', 'ग' to 'g', 'घ' to 'g', 'ङ' to 'n', 'च' to 'k', 'छ' to 'k', 'ज' to 'j', 'झ' to 'j', 'ञ' to 'n',
        'ट' to 't', 'ठ' to 't', 'ड' to 'd', 'ढ' to 'd', 'ण' to 'n', 'त' to 't', 'थ' to 't', 'द' to 'd', 'ध' to 'd', 'न' to 'n',
        'प' to 'p', 'फ' to 'p', 'ब' to 'b', 'भ' to 'b', 'म' to 'm', 'य' to '-', 'र' to 'r', 'ल' to 'l', 'ळ' to 'l', 'व' to 'v',
        'श' to 's', 'ष' to 's', 'स' to 's', 'ह' to '-', 'ं' to 'n', 'ँ' to 'n')

    fun key(s: String): String {
        val sb = StringBuilder()
        for (ch in s.lowercase()) {
            val m = dev[ch]
            when {
                m != null -> if (m != '-') sb.append(m)
                ch in '\u0900'..'\u097F' -> {}
                ch in 'a'..'z' -> sb.append(ch)
            }
        }
        var t = sb.toString()
        for ((a, b) in listOf("ph" to "p", "sh" to "s", "ch" to "k", "kh" to "k", "gh" to "g", "th" to "t", "dh" to "d", "bh" to "b", "wh" to "v")) t = t.replace(a, b)
        val out = StringBuilder()
        for (ch in t) {
            val r = when (ch) {
                'a', 'e', 'i', 'o', 'u', 'y', 'h' -> ""
                'c', 'q' -> "k"; 'w' -> "v"; 'f' -> "p"; 'z' -> "j"; 'x' -> "ks"
                else -> ch.toString()
            }
            for (c in r) if (out.isEmpty() || out.last() != c) out.append(c)
        }
        return out.toString()
    }

    fun same(spoken: String, label: String): Boolean {
        val x = key(spoken); val y = key(label)
        if (x.length < 3 || y.length < 3) return false
        return x == y || (x.length >= 5 && Fuzzy.lev(x, y) <= 1)
    }
}
