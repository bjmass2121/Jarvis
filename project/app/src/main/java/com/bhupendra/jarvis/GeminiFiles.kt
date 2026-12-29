package com.bhupendra.jarvis

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Uploads big audio / video files to Gemini (resumable upload), waits until Google has processed them, and returns a file reference. */
object GeminiFiles {
    class Uploaded(val uri: String, val mime: String, val key: String)

    fun upload(cr: ContentResolver, uri: Uri, mime: String, name: String, size: Long, onProgress: (Int) -> Unit): Uploaded {
        val key = KeyPool.first().ifBlank { throw Exception("No Gemini API key available") }
        val start = URL("https://generativelanguage.googleapis.com/upload/v1beta/files").openConnection() as HttpURLConnection
        val upUrl: String
        try {
            start.requestMethod = "POST"; start.doOutput = true; start.connectTimeout = 15000; start.readTimeout = 30000
            start.setRequestProperty("x-goog-api-key", key)
            start.setRequestProperty("X-Goog-Upload-Protocol", "resumable"); start.setRequestProperty("X-Goog-Upload-Command", "start")
            if (size > 0) start.setRequestProperty("X-Goog-Upload-Header-Content-Length", size.toString())
            start.setRequestProperty("X-Goog-Upload-Header-Content-Type", mime)
            start.setRequestProperty("Content-Type", "application/json")
            start.outputStream.use { it.write(JSONObject().put("file", JSONObject().put("display_name", name.take(80))).toString().toByteArray()) }
            val code = start.responseCode
            if (code !in 200..299) {
                val t = start.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw ApiError(code, try { JSONObject(t).getJSONObject("error").getString("message") } catch (_: Exception) { t.take(160) })
            }
            upUrl = start.getHeaderField("x-goog-upload-url") ?: throw Exception("The upload could not be started")
        } finally { try { start.disconnect() } catch (_: Exception) { } }

        val c = URL(upUrl).openConnection() as HttpURLConnection
        val fileJson: JSONObject
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 180000
            if (size > 0) c.setFixedLengthStreamingMode(size) else c.setChunkedStreamingMode(262144)
            c.setRequestProperty("X-Goog-Upload-Offset", "0"); c.setRequestProperty("X-Goog-Upload-Command", "upload, finalize")
            var sent = 0L; var lastPct = -1
            (cr.openInputStream(uri) ?: throw Exception("Unable to open the file")).use { ins ->
                c.outputStream.use { os ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        os.write(buf, 0, n); sent += n
                        if (size > 0) { val pct = (sent * 100 / size).toInt(); if (pct != lastPct) { lastPct = pct; onProgress(pct) } }
                    }
                }
            }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiError(code, try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(160) })
            fileJson = JSONObject(txt).getJSONObject("file")
        } finally { try { c.disconnect() } catch (_: Exception) { } }

        val fname = fileJson.getString("name")
        val furi = fileJson.getString("uri")
        var state = fileJson.optString("state", "ACTIVE")
        var waited = 0
        while (state == "PROCESSING" && waited < 120) {
            Thread.sleep(2000); waited += 2
            val g = URL("https://generativelanguage.googleapis.com/v1beta/$fname").openConnection() as HttpURLConnection
            try {
                g.connectTimeout = 10000; g.readTimeout = 15000; g.setRequestProperty("x-goog-api-key", key)
                if (g.responseCode in 200..299) state = JSONObject(g.inputStream.bufferedReader().use { it.readText() }).optString("state", "ACTIVE")
            } finally { try { g.disconnect() } catch (_: Exception) { } }
        }
        if (state == "FAILED") throw Exception("Google could not process this file. Try another file or format.")
        if (state == "PROCESSING") throw Exception("The file is still being processed. Please attach it again shortly.")
        return Uploaded(furi, mime, key)
    }
}
