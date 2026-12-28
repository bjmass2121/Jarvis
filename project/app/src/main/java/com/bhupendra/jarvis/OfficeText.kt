package com.bhupendra.jarvis

import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** Reads text out of Word / PowerPoint / Excel / OpenDocument / RTF files on the phone (no internet, no library). */
object OfficeText {
    private fun zipEntries(bytes: ByteArray, want: (String) -> Boolean): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (want(e.name)) out[e.name] = z.readBytes()
            }
        }
        return out
    }

    private fun parser(xml: ByteArray): XmlPullParser = android.util.Xml.newPullParser().also { it.setInput(ByteArrayInputStream(xml), "UTF-8") }

    private fun runs(xml: ByteArray, textTags: Set<String>, breakTags: Set<String>, allText: Boolean = false): String {
        val p = parser(xml); val sb = StringBuilder(); var inText = allText
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> { if (p.name in textTags) inText = true; if (p.name == "w:tab" || p.name == "text:tab") sb.append('\t'); if (p.name == "w:br" || p.name == "text:line-break") sb.append('\n') }
                XmlPullParser.TEXT -> if (inText) sb.append(p.text)
                XmlPullParser.END_TAG -> { if (!allText && p.name in textTags) inText = false; if (p.name in breakTags) sb.append('\n') }
            }
            ev = p.next()
        }
        return sb.toString()
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else break }
        return n - 1
    }

    private fun sharedStrings(xml: ByteArray?): List<String> {
        if (xml == null) return emptyList()
        val p = parser(xml); val out = ArrayList<String>(); val cur = StringBuilder(); var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> if (p.name == "t") inT = true
                XmlPullParser.TEXT -> if (inT) cur.append(p.text)
                XmlPullParser.END_TAG -> { if (p.name == "t") inT = false; if (p.name == "si") { out.add(cur.toString()); cur.setLength(0) } }
            }
            ev = p.next()
        }
        return out
    }

    private fun sheet(xml: ByteArray, shared: List<String>): String {
        val p = parser(xml); val sb = StringBuilder(); val row = ArrayList<String>()
        var type = ""; var col = 0; val cur = StringBuilder(); var inV = false; var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "c" -> { type = p.getAttributeValue(null, "t") ?: ""; col = colIndex(p.getAttributeValue(null, "r") ?: ""); cur.setLength(0) }
                    "v" -> inV = true
                    "t" -> inT = true
                }
                XmlPullParser.TEXT -> if (inV || inT) cur.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v" -> inV = false
                    "t" -> inT = false
                    "c" -> {
                        val raw = cur.toString()
                        val v = if (type == "s") shared.getOrNull(raw.toIntOrNull() ?: -1) ?: raw else raw
                        while (col >= 0 && row.size < col) row.add("")
                        row.add(v)
                    }
                    "row" -> { sb.append(row.joinToString("\t").trimEnd()).append('\n'); row.clear() }
                }
            }
            ev = p.next()
        }
        return sb.toString()
    }

    fun extract(ext: String, bytes: ByteArray): String? = when (ext) {
        "docx", "docm", "dotx" -> zipEntries(bytes) { it == "word/document.xml" }["word/document.xml"]?.let { runs(it, setOf("w:t"), setOf("w:p")) }
        "pptx", "pptm", "ppsx" -> {
            val slides = zipEntries(bytes) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            slides.entries.sortedBy { Regex("(\\d+)").find(it.key.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0 }
                .mapIndexed { i, e -> "--- Slide ${i + 1} ---\n" + runs(e.value, setOf("a:t"), setOf("a:p")) }.joinToString("\n")
        }
        "xlsx", "xlsm" -> {
            val ents = zipEntries(bytes) { it == "xl/sharedStrings.xml" || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) }
            val shared = sharedStrings(ents["xl/sharedStrings.xml"])
            ents.entries.filter { it.key.startsWith("xl/worksheets/") }.sortedBy { Regex("(\\d+)").find(it.key.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0 }
                .mapIndexed { i, e -> "--- Sheet ${i + 1} ---\n" + sheet(e.value, shared) }.joinToString("\n")
        }
        "odt", "odp", "ods", "ott" -> zipEntries(bytes) { it == "content.xml" }["content.xml"]?.let { runs(it, emptySet(), setOf("text:p", "text:h", "table:table-row"), true) }
        else -> null
    }

    fun rtf(text: String): String {
        var t = text.replace(Regex("\\\\'([0-9a-fA-F]{2})")) { String(byteArrayOf(it.groupValues[1].toInt(16).toByte()), Charsets.ISO_8859_1) }
        t = t.replace(Regex("\\\\u(-?\\d+)\\??")) { (it.groupValues[1].toInt().let { n -> if (n < 0) n + 65536 else n }).toChar().toString() }
        t = t.replace(Regex("\\\\(par|line|sect)\\b ?"), "\n").replace("\\tab", "\t")
        t = t.replace(Regex("\\{\\\\\\*[^{}]*\\}"), "").replace(Regex("\\\\[a-zA-Z]+-?\\d* ?"), "").replace(Regex("[{}]"), "")
        return t.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Old binary .doc / .ppt / .xls: pulls out readable text runs. It is approximate, so the caller tells the user. */
    fun legacy(b: ByteArray): String {
        val u16 = StringBuilder(); val run = StringBuilder()
        fun flush(sb: StringBuilder) { if (run.length >= 6) sb.append(run).append('\n'); run.setLength(0) }
        var i = 0
        while (i + 1 < b.size) {
            val lo = b[i].toInt() and 0xFF; val hi = b[i + 1].toInt() and 0xFF
            if (hi == 0 && (lo in 32..126 || lo == 9 || lo == 10 || lo == 13)) { run.append(if (lo == 13) '\n' else lo.toChar()); i += 2 }
            else if (hi == 0x09 && lo <= 0x7F) { run.append(((hi shl 8) or lo).toChar()); i += 2 }
            else { flush(u16); i++ }
        }
        flush(u16)
        val a8 = StringBuilder(); run.setLength(0)
        for (x in b) {
            val c = x.toInt() and 0xFF
            if (c in 32..126 || c == 9 || c == 10 || c == 13) run.append(if (c == 13) '\n' else c.toChar()) else flush(a8)
        }
        flush(a8)
        val best = if (u16.length >= a8.length / 2) u16 else a8
        return best.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
