package com.bhupendra.jarvis

/**
 * Times are spoken the way people say them in Hindi: "10:01 PM" -> "raat das baj kar ek minute", "11:10" -> "subah gyarah baj kar das minute".
 * Only the spoken voice is changed; the text on screen stays "10:01 PM".
 */
object SpokenTime {
    private val N = listOf("shunya", "ek", "do", "teen", "char", "paanch", "chhah", "saat", "aath", "nau", "das", "gyarah", "barah", "terah", "chaudah", "pandrah", "solah", "satrah", "atharah", "unnis",
        "bees", "ikkis", "baais", "teis", "chaubis", "pachchis", "chhabbis", "sattais", "atthais", "unatis", "tees", "ikatis", "battis", "taintis", "chauntis", "paintis", "chhattis", "saintis", "adtis", "unchalis",
        "chalis", "iktalis", "bayalis", "taintalis", "chauvalis", "paintalis", "chhiyalis", "saintalis", "adtalis", "unchas", "pachas", "ikyavan", "bavan", "tirpan", "chauvan", "pachpan", "chhappan", "sattavan", "atthavan", "unsath")
    private val RX = Regex("(?<![\\d:])(\\d{1,2}):(\\d{2})(?!\\d)\\s*([aApP]\\.?[mM]\\.?)?")

    private fun hour12(h24: Int): Int { val h = h24 % 12; return if (h == 0) 12 else h }
    private fun period(h24: Int) = when (h24) { in 4..11 -> "subah"; in 12..15 -> "dopahar"; in 16..19 -> "shaam"; else -> "raat" }

    fun convert(text: String): String = RX.replace(text) { m ->
        var h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
        val min = m.groupValues[2].toIntOrNull() ?: return@replace m.value
        if (min > 59 || h > 24) return@replace m.value
        val ap = m.groupValues[3].lowercase().replace(".", "")
        if (ap == "pm" && h < 12) h += 12
        if (ap == "am" && h == 12) h = 0
        if (h == 24) h = 0
        val p = period(h)
        val hh = N[hour12(h)]
        when (min) {
            0 -> "$p $hh baje"
            else -> "$p $hh baj kar " + N[min] + " minute"
        }
    }
}
