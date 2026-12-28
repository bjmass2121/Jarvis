package com.bhupendra.jarvis

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

enum class Kind { SIMPLE, ACTION, COMPLEX }

/** Finds every Gemini model this API key can use and orders them for the kind of request (fast lite for chat, flash for phone actions, flash/pro for hard questions). */
object Models {
    private val sp get() = JarvisApp.app.getSharedPreferences("models", 0)
    @Volatile private var list: List<String> = emptyList()
    @Volatile private var imgs: List<String> = emptyList()
    @Volatile private var refreshing = false
    private val BAD = Regex("image|tts|embed|aqa|imagen|veo|live|audio|robotics|computer|learnlm|vision|gemma|banana")

    private fun load() {
        if (list.isEmpty()) list = (sp.getString("list", "") ?: "").split(",").filter { it.isNotBlank() }
        if (imgs.isEmpty()) imgs = (sp.getString("imgs", "") ?: "").split(",").filter { it.isNotBlank() }
    }

    fun refreshIfStale() {
        load()
        val age = System.currentTimeMillis() - sp.getLong("time", 0)
        if (Prefs.apiKey.isBlank() || refreshing || (list.isNotEmpty() && age < 12 * 3600 * 1000L && sp.contains("imgs"))) return
        refreshing = true
        thread(name = "models") {
            try {
                val names = ArrayList<String>()
                val imgNames = ArrayList<String>()
                var token: String? = null; var pages = 0
                do {
                    val u = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100" + (token?.let { "&pageToken=$it" } ?: "")
                    val c = URL(u).openConnection() as HttpURLConnection
                    c.connectTimeout = 6000; c.readTimeout = 8000
                    c.setRequestProperty("x-goog-api-key", KeyPool.first())
                    if (c.responseCode !in 200..299) break
                    val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val arr = j.optJSONArray("models")
                    for (i in 0 until (arr?.length() ?: 0)) {
                        val m = arr!!.getJSONObject(i)
                        val name = m.optString("name").removePrefix("models/")
                        val ms = m.optJSONArray("supportedGenerationMethods")
                        val ok = ms != null && (0 until ms.length()).any { ms.getString(it) == "generateContent" }
                        if (ok && name.startsWith("gemini") && !BAD.containsMatchIn(name)) names += name
                        else if (ok && name.startsWith("gemini") && name.contains("image") && !name.contains("imagen")) imgNames += name
                    }
                    token = j.optString("nextPageToken").ifEmpty { null }; pages++
                } while (token != null && pages < 4)
                if (names.isNotEmpty()) {
                    list = names; imgs = imgNames
                    sp.edit().putString("imgs", imgNames.joinToString(",")).putString("list", names.joinToString(",")).putLong("time", System.currentTimeMillis()).apply()
                }
            } catch (_: Exception) {
            } finally { refreshing = false }
        }
    }

    private fun tier(n: String) = when { n.contains("lite") -> 0; n.contains("flash") -> 1; n.contains("pro") -> 2; else -> 3 }
    private fun ver(n: String): Double =
        if (n.contains("latest")) 50.0 else Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    private fun stable(n: String) = !(n.contains("preview") || n.contains("exp"))

    /** Image-capable Gemini models, best first; the app's saved image model is tried first. */
    fun imageModels(): List<String> {
        load()
        val found = imgs.sortedWith(compareBy<String>({ !stable(it) }, { -ver(it) }))
        return (listOf(Prefs.IMAGE_MODEL) + found + listOf("gemini-2.5-flash-image")).distinct()
    }

    fun order(kind: Kind): List<String> {
        load()
        val rank = when (kind) {
            Kind.SIMPLE -> intArrayOf(0, 1, 2, 3)
            Kind.ACTION -> intArrayOf(1, 0, 2, 3)
            Kind.COMPLEX -> intArrayOf(2, 0, 1, -1)
        }
        val head = if (list.isNotEmpty()) list.sortedWith(compareBy({ rank[tier(it)] }, { -ver(it) }, { !stable(it) }))
        else listOf(if (kind == Kind.SIMPLE) "gemini-flash-lite-latest" else "gemini-flash-latest")
        return (head + listOf(Prefs.model) + Prefs.FALLBACK_MODELS).distinct()
    }
}

/** Cancels work from an older command as soon as a new command starts. */
object Cancel {
    @Volatile var epoch: Int = 0
    fun bump() { epoch++ }
    fun alive(token: Int) = token == epoch
    fun token() = epoch
}
