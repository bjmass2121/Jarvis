package com.bhupendra.jarvis

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Several Gemini keys, used in order. When one key hits its quota for a model, the next key is used for the same call
 * (no failed command). Google counts quota per project, so keys only help if each comes from a different Google project.
 */
object KeyPool {
    private val until = ConcurrentHashMap<String, Long>()

    fun all(): List<String> = Prefs.keysRaw.split(Regex("[\\s,;]+")).map { it.trim() }.filter { it.length >= 10 }.distinct().take(200)
    fun count() = all().size
    fun first(): String = all().firstOrNull().orEmpty()

    private fun cd(k: String, m: String) = maxOf(until[k] ?: 0L, until[k + "|" + m] ?: 0L)

    /** While a big uploaded file is being used, requests must go with the same key that uploaded it. */
    @Volatile var pinned: String? = null

    fun pick(model: String): String? {
        val now = System.currentTimeMillis()
        val p = pinned
        if (p != null && all().contains(p)) return if (cd(p, model) <= now) p else null
        return all().firstOrNull { cd(it, model) <= now }
    }

    private fun note(k: String, model: String, e: ApiError): Boolean {
        val now = System.currentTimeMillis()
        return when {
            e.code == 429 -> {
                val long = e.message?.contains("limit: 0", true) == true || e.message?.contains("per day", true) == true || e.message?.contains("perday", true) == true
                until[k + "|" + model] = now + (if (long) 6 * 3600_000L else 45_000L); true
            }
            e.code == 403 || (e.code == 400 && e.message?.contains("API key", true) == true) -> { until[k] = now + 6 * 3600_000L; true }
            else -> false
        }
    }

    /** Runs call(key); on quota/invalid-key errors it moves to the next key for the same request. */
    fun <T> run(model: String, call: (String) -> T): T {
        var last: ApiError? = null
        val tried = HashSet<String>()
        while (true) {
            val k = pick(model)?.takeIf { it !in tried } ?: break
            tried += k
            try { return call(k) } catch (e: ApiError) { last = e; if (!note(k, model, e)) throw e }
        }
        throw last ?: ApiError(429, "All Gemini keys are over quota")
    }

    /** Opens a streaming POST, trying the next key when one is out of quota. */
    fun openStream(model: String, url: URL, payload: ByteArray, readMs: Int): HttpURLConnection {
        var last: ApiError? = null
        val tried = HashSet<String>()
        while (true) {
            val k = pick(model)?.takeIf { it !in tried } ?: break
            tried += k
            val c = url.openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 6000; c.readTimeout = readMs
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", k)
            c.outputStream.use { it.write(payload) }
            val code = c.responseCode
            if (code in 200..299) return c
            val txt = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            val msg = try { org.json.JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(200) }
            val e = ApiError(code, msg)
            last = e
            if (!note(k, model, e)) throw e
        }
        throw last ?: ApiError(429, "All Gemini keys are over quota")
    }
}
