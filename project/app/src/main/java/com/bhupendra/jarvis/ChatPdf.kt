package com.bhupendra.jarvis

import android.content.ContentValues
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan

/** Builds a PDF of a whole chat (A4, real text, multiple pages) and saves it to Downloads/Jarvis. */
object ChatPdf {
    fun build(title: String, msgs: List<ChatStore.Msg>, render: (String) -> CharSequence): ByteArray {
        val pw = 595; val ph = 842; val margin = 40
        val full = SpannableStringBuilder()
        fun add(t: CharSequence, vararg spans: Any) { val s = full.length; full.append(t); spans.forEach { full.setSpan(it, s, full.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }
        add(title.ifBlank { "Jarvis AI Chat" } + "\n", StyleSpan(Typeface.BOLD), RelativeSizeSpan(1.5f))
        add(java.text.SimpleDateFormat("d MMM yyyy, h:mm a", java.util.Locale.US).format(java.util.Date()) + "\n\n", ForegroundColorSpan(0xFF666666.toInt()))
        for (m in msgs) {
            if (m.text.isBlank() && m.image.isBlank()) continue
            val user = m.role == "user"
            add((if (user) "Aap" else "AI") + "\n", StyleSpan(Typeface.BOLD), ForegroundColorSpan(if (user) 0xFF20808D.toInt() else 0xFF111111.toInt()))
            if (m.image.isNotBlank()) full.append("[AI ne image banayi]\n")
            if (user && m.atts.isNotEmpty()) full.append("[Attached: " + m.atts.joinToString(", ") { it.name } + "]\n")
            full.append(if (user) m.text else render(m.text))
            full.append("\n\n")
        }
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = 0xFF111111.toInt(); typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
        val layout = StaticLayout.Builder.obtain(full, 0, full.length, tp, pw - 2 * margin).setLineSpacing(2f, 1f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        val doc = PdfDocument()
        val usable = ph - 2 * margin
        var line = 0; var pageNo = 1
        while (line < layout.lineCount) {
            val top = layout.getLineTop(line)
            var end = line
            while (end + 1 < layout.lineCount && layout.getLineBottom(end + 1) - top <= usable) end++
            val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pageNo).create())
            val c = page.canvas
            c.save()
            c.translate(margin.toFloat(), margin - top.toFloat())
            c.clipRect(0f, top.toFloat(), (pw - 2 * margin).toFloat(), layout.getLineBottom(end).toFloat())
            layout.draw(c)
            c.restore()
            doc.finishPage(page)
            line = end + 1; pageNo++
        }
        val bo = java.io.ByteArrayOutputStream()
        doc.writeTo(bo); doc.close()
        return bo.toByteArray()
    }

    /** Returns (uri or null, readable path). */
    fun save(name: String, bytes: ByteArray): Pair<Uri?, String> {
        val ctx = JarvisApp.app
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe); put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Jarvis")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw Exception("Could not save the PDF.")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw Exception("Could not write the PDF.")
            return uri to "Downloads/Jarvis/$safe"
        }
        val dir = ctx.getExternalFilesDir("pdf") ?: throw Exception("Storage is unavailable.")
        val f = java.io.File(dir, safe); f.writeBytes(bytes)
        return null to f.path
    }

    /** Saves any file to Downloads/Jarvis (Android 10+) and returns (uri, readable path). */
    fun saveAny(name: String, mime: String, bytes: ByteArray): Pair<Uri?, String> {
        val ctx = JarvisApp.app
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe); put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Jarvis")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw Exception("Could not save the file.")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw Exception("Could not write the file.")
            return uri to "Downloads/Jarvis/$safe"
        }
        val dir = ctx.getExternalFilesDir("files") ?: throw Exception("Storage is unavailable.")
        val f = java.io.File(dir, safe); f.writeBytes(bytes)
        return null to f.path
    }
}
