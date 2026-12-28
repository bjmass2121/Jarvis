package com.bhupendra.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Services that give free AI models through an API key, the keys the user added, and each key's usable models. */
object Providers {
    class Prov(val id: String, val name: String, val base: String, val signup: String, val keyRx: Regex, val speed: Double, val best: String, val custom: Boolean = false)
    class Entry(val id: String, val prov: Prov, val key: String) {
        val masked: String get() = if (key.length <= 10) "****" else key.take(5) + "\u2026" + key.takeLast(4)
    }
    class M(val id: String, val score: Int, val speed: Double)
    class AddResult(val ok: Boolean, val msg: String, val choose: Boolean = false)

    val list = listOf(
        Prov("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "https://aistudio.google.com/apikey", Regex("^AIza[0-9A-Za-z_\\-]{20,}$"), 0.75, "Gemini Flash / Pro (free tier, with images, files and web search)"),
        Prov("groq", "Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys", Regex("^gsk_[0-9A-Za-z]{20,}$"), 1.0, "GPT-OSS 120B, Llama 70B, Qwen (sabse tez)"),
        Prov("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "https://openrouter.ai/keys", Regex("^sk-or-[0-9A-Za-z_\\-]{20,}$"), 0.45, "Free models: DeepSeek, Qwen, Llama, GPT-OSS (within the daily limit)"),
        Prov("sambanova", "SambaNova", "https://api.sambanova.ai/v1", "https://cloud.sambanova.ai/apis", Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"), 0.9, "GPT-OSS 120B, Gemma 31B (free tier, chhoti daily limit)"),
        Prov("nvidia", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1", "https://build.nvidia.com/settings/api-keys", Regex("^nvapi-[0-9A-Za-z_\\-]{20,}$"), 0.45, "Nemotron, Llama, DeepSeek, Qwen (free developer catalog)"))

    fun byId(id: String): Prov = allProv().first { it.id == id }

    // services the user added by key + URL (anything that speaks the OpenAI chat API)
    private fun customList(): List<Prov> {
        val a = try { JSONArray(sp.getString("custom", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Prov(it.optString("id"), it.optString("name"), it.optString("base"), "", Regex("^$"), 0.6, "Custom service", true) } }
    }
    fun allProv(): List<Prov> = list + customList()

    private fun registerCustom(base: String): Prov {
        val id = "c_" + Integer.toHexString(base.lowercase().hashCode())
        customList().firstOrNull { it.id == id }?.let { return it }
        val host = try { URL(base).host.removePrefix("www.").removePrefix("api.") } catch (_: Exception) { base }
        val name = host.substringBefore('.').replaceFirstChar { it.uppercase() }.ifBlank { "Custom" }
        val a = try { JSONArray(sp.getString("custom", "[]")) } catch (_: Exception) { JSONArray() }
        a.put(JSONObject().put("id", id).put("name", name).put("base", base))
        sp.edit().putString("custom", a.toString()).apply()
        return Prov(id, name, base, "", Regex("^$"), 0.6, "Custom service", true)
    }

    /**
     * Proves a key works with this address and returns a model id, or null. Many services list their models without a key,
     * so a successful /models call proves nothing: a tiny chat request is sent too (a 401/403 means the key is not theirs).
     */
    private val trace = ConcurrentHashMap<String, String>()

    private fun probe(base: String, key: String, strict: Boolean = true): String? {
        val b = base.trimEnd('/')
        val ids = ArrayList<String>()
        val c = URL("$b/models").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 5000; c.readTimeout = 7000
            c.setRequestProperty("Authorization", "Bearer $key"); c.setRequestProperty("Accept", "application/json")
            val rc = c.responseCode
            if (rc !in 200..299) { trace[b] = "answered $rc"; return null }
            val txt = c.inputStream.bufferedReader().use { it.readText() }
            val arr = if (txt.trimStart().startsWith("[")) JSONArray(txt) else JSONObject(txt).let { it.optJSONArray("data") ?: it.optJSONArray("models") }
            if (arr != null) for (k in 0 until arr.length()) { val o = arr.optJSONObject(k) ?: continue; val id = o.optString("id").ifBlank { o.optString("name") }; if (id.isNotBlank() && !ModelQuality.excluded(id)) ids.add(id); if (ids.size >= 3) break }
        } catch (_: Exception) { trace[b] = "not reachable"; return null } finally { try { c.disconnect() } catch (_: Exception) { } }
        if (ids.isEmpty()) { trace[b] = "no model list"; return null }
        // when the model list refuses a made-up key, the list itself proves the real key is valid (no chat request needed)
        val bogus = URL("$b/models").openConnection() as HttpURLConnection
        try {
            bogus.connectTimeout = 5000; bogus.readTimeout = 7000
            bogus.setRequestProperty("Authorization", "Bearer jarvis-invalid-key-0000"); bogus.setRequestProperty("Accept", "application/json")
            if (bogus.responseCode == 401 || bogus.responseCode == 403) return ids[0]
        } catch (_: Exception) { } finally { try { bogus.disconnect() } catch (_: Exception) { } }
        for (id in ids) {
            val code = chatCode(b, key, id)
            if (code == 401 || code == 403) { trace[b] = "rejected the key ($code)"; return null }
            val ok = code in 200..299 || code == 429 || code == 402 || (!strict && code in 400..499)
            if (!ok) continue
            // control: the same request with a made-up key. If the service answers it the same way, it does not check keys, so nothing was proven.
            val ctl = chatCode(b, "jarvis-invalid-key-0000", id)
            if (ctl == code) trace[b] = "does not check keys"
            return if (ctl != code) id else null
        }
        return null
    }

    private fun traceSummary(): String {
        if (trace.isEmpty()) return ""
        val g = trace.values.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.joinToString(", ") { it.key + " x" + it.value }
        return " Checked " + trace.size + " services: " + g + "."
    }

    private fun chatCode(base: String, key: String, model: String): Int {
        val ch = URL("$base/chat/completions").openConnection() as HttpURLConnection
        return try {
            ch.requestMethod = "POST"; ch.doOutput = true; ch.connectTimeout = 6000; ch.readTimeout = 12000
            ch.setRequestProperty("Authorization", "Bearer $key"); ch.setRequestProperty("Content-Type", "application/json")
            ch.outputStream.use { it.write(JSONObject().put("model", model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi"))).put("max_tokens", 1).toString().toByteArray()) }
            ch.responseCode
        } catch (_: Exception) { -1 } finally { try { ch.disconnect() } catch (_: Exception) { } }
    }

    // ---------- Cloudflare Workers AI: needs the account id as well as the token ----------
    private val CF_ID = Regex("^[0-9a-fA-F]{32}$")
    private fun cfBase(account: String) = "https://api.cloudflare.com/client/v4/accounts/" + account.lowercase() + "/ai/v1"
    fun isCloudflare(base: String) = base.contains("api.cloudflare.com/client/v4/accounts/")

    /** A Cloudflare API token is 40 letters, digits, _ or -. If it may list its account, the account id is found automatically. */
    private fun cfDiscover(token: String): String? {
        if (!(token.startsWith("cfut_") || token.startsWith("cfat_") || token.startsWith("cfk_") || Regex("^[A-Za-z0-9_\\-]{40}$").matches(token))) return null
        val c = URL("https://api.cloudflare.com/client/v4/accounts").openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 6000; c.readTimeout = 8000; c.setRequestProperty("Authorization", "Bearer $token")
            if (c.responseCode !in 200..299) null
            else JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("result")?.let { a -> if (a.length() >= 1) a.getJSONObject(0).optString("id").takeIf { CF_ID.matches(it) } else null }
        } catch (_: Exception) { null } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    /** 200 or 429 = the token works for this account; 401/403 = it does not. */
    private fun cfVerify(base: String, token: String): Int = cfChat(base, token).first

    /** One tiny chat request; returns the status code and the body, so Cloudflare's own error text can be shown. */
    private fun cfChat(base: String, token: String): Pair<Int, String> {
        val ch = URL("$base/chat/completions").openConnection() as HttpURLConnection
        return try {
            ch.requestMethod = "POST"; ch.doOutput = true; ch.connectTimeout = 7000; ch.readTimeout = 15000
            ch.setRequestProperty("Authorization", "Bearer $token"); ch.setRequestProperty("Content-Type", "application/json")
            ch.outputStream.use { it.write(JSONObject().put("model", "@cf/meta/llama-3.1-8b-instruct").put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi"))).put("max_tokens", 1).toString().toByteArray()) }
            val code = ch.responseCode
            code to ((if (code in 200..299) ch.inputStream else ch.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (_: Exception) { -1 to "" } finally { try { ch.disconnect() } catch (_: Exception) { } }
    }

    private fun httpGet(url: String, token: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 7000; c.readTimeout = 10000; c.setRequestProperty("Authorization", "Bearer $token")
            val code = c.responseCode
            code to ((if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
        } catch (_: Exception) { -1 to "" } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    /** Why Cloudflare refused: Cloudflare's own message, and whether the token itself is valid (then the permission or the Account ID is wrong). */
    private fun cfExplain(account: String, token: String, code: Int, body: String): String {
        val said = (try { JSONObject(body).optJSONArray("errors")?.optJSONObject(0)?.let { it.optString("message") + " (code " + it.optInt("code") + ")" } } catch (_: Exception) { null }) ?: body.take(120)
        val user = httpGet("https://api.cloudflare.com/client/v4/user/tokens/verify", token)
        val valid = (user.first == 200 && user.second.contains("active")) ||
            httpGet("https://api.cloudflare.com/client/v4/accounts/$account/tokens/verify", token).let { it.first == 200 && it.second.contains("active") }
        return if (valid) "Cloudflare accepts the token itself, but not for Workers AI on this account (HTTP $code: $said). Create the token from the 'Workers AI' template, or give it the permission Workers AI > Read and Edit for this account, and check that the Account ID is the one the token belongs to."
        else "Cloudflare says this is not a valid API token (HTTP $code: $said). Copy the token value itself (it is shown only once when the token is created), not the token name, the Global API Key or the Account ID. If it was lost, create a new one: Cloudflare dashboard > Workers AI > Use REST API > Create a Workers AI API token."
    }

    private fun reachable(base: String): Boolean {
        val c = URL(base.trimEnd('/') + "/models").openConnection() as HttpURLConnection
        return try { c.connectTimeout = 5000; c.readTimeout = 6000; c.setRequestProperty("Authorization", "Bearer jarvis-invalid-key-0000"); c.responseCode; true } catch (_: Exception) { false } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    /** Once after this update: keys that an older version filed under the wrong service (several different keys all showing as one service) are checked again and re-identified. */
    fun recheckOnce() {
        if (sp.getBoolean("recheck_v2", false)) return
        var moved = 0
        for ((pid, k) in stored()) {
            val p = allProv().firstOrNull { it.id == pid } ?: continue
            if (!p.custom || isCloudflare(p.base)) continue
            if (!reachable(p.base)) return   // offline: try again next time
            if (probe(p.base, k, false) == null) {
                saveStored(stored().filter { !(it.first == pid && it.second == k) })
                savePending(pending() + k)
                Catalog.forget(pid + ":" + k.takeLast(8))
                moved++
            }
        }
        sp.edit().putBoolean("recheck_v2", true).apply()
        if (moved > 0) { retryPending(); Backup.saveAsync(true) }
    }

    /** (name, address) of every service Jarvis knows, for the "which service is this key from?" list. */
    fun serviceChoices(): List<Pair<String, String>> {
        val nice = mapOf("aliyuncs" to "Alibaba Qwen", "bigmodel" to "Zhipu GLM", "z" to "Z.ai", "x" to "xAI", "moonshot" to "Moonshot Kimi", "huggingface" to "Hugging Face", "vercel" to "Vercel AI Gateway", "nvidia" to "NVIDIA", "openai" to "OpenAI")
        return CANDIDATES.map { b ->
            val host = try { URL(b).host } catch (_: Exception) { b }
            val parts = host.split('.'); val core = if (parts.size >= 2) parts[parts.size - 2] else parts[0]
            (nice[core] ?: core.replaceFirstChar { it.uppercase() }) to b
        }.distinctBy { it.first }.sortedBy { it.first } + listOf("Cloudflare Workers AI" to "cloudflare")
    }

    private val CANDIDATES = listOf(
        "https://api.mistral.ai/v1", "https://api.cerebras.ai/v1", "https://api.together.xyz/v1", "https://api.deepinfra.com/v1/openai", "https://api.fireworks.ai/inference/v1",
        "https://api.hyperbolic.xyz/v1", "https://api.x.ai/v1", "https://api.deepseek.com/v1", "https://api.openai.com/v1", "https://api.moonshot.ai/v1", "https://api.novita.ai/v3/openai",
        "https://api.studio.nebius.com/v1", "https://api.scaleway.ai/v1", "https://router.huggingface.co/v1", "https://api.siliconflow.com/v1", "https://api.z.ai/api/paas/v4",
        "https://open.bigmodel.cn/api/paas/v4", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "https://ai-gateway.vercel.sh/v1", "https://api.cohere.ai/compatibility/v1",
        "https://api.venice.ai/api/v1", "https://api.sambanova.ai/v1", "https://api.groq.com/openai/v1", "https://openrouter.ai/api/v1", "https://integrate.api.nvidia.com/v1",
        "https://vaaya.ai/api/llm/v1", "https://api.lambda.ai/v1", "https://api.kluster.ai/v1", "https://inference.baseten.co/v1", "https://api.upstage.ai/v1", "https://api.ai21.com/studio/v1", "https://llm.chutes.ai/v1", "https://opencode.ai/inference/openai/v1")

    /** The API address for a key the app does not know: the user's URL, or the first known service that accepts the key. */
    private fun detectBase(key: String, hint: String): String? {
        if (hint.isNotBlank()) {
            var b = hint.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models")
            if (!b.startsWith("http")) b = "https://$b"
            for (cand in listOf(b, "$b/v1")) if (probe(cand, key, false) != null) return cand
            // the user named the service: if it answers at all, accept the key (some services have no model list to prove it with)
            if (reachable(b)) return b
            return null
        }
        trace.clear()
        fun race(list: List<String>, ms: Long): String? {
            val found = java.util.concurrent.ConcurrentHashMap<Int, String>()
            val threads = list.mapIndexed { i, b -> Thread { if (probe(b, key) != null) found[i] = b }.also { it.start() } }
            val end = System.currentTimeMillis() + ms
            for (t in threads) { val left = end - System.currentTimeMillis(); if (left > 0) try { t.join(left) } catch (_: Exception) { } }
            return found.entries.minByOrNull { it.key }?.value
        }
        val first = likely(key)
        if (first.isNotEmpty()) race(first, 9_000L)?.let { return it }
        return race(CANDIDATES.filter { it !in first }, 18_000L)
    }
    private val sp get() = JarvisApp.app.getSharedPreferences("providers", 0)

    private fun stored(): List<Pair<String, String>> {
        val known = allProv().map { it.id }
        val a = try { JSONArray(sp.getString("keys", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { it.optString("p") to it.optString("k") } }.filter { it.second.isNotBlank() && it.first in known }
    }
    private fun saveStored(l: List<Pair<String, String>>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("p", it.first).put("k", it.second)) }
        sp.edit().putString("keys", a.toString()).apply()
    }

    fun entries(): List<Entry> {
        val out = ArrayList<Entry>()
        for (k in KeyPool.all()) out.add(Entry("gemini:" + k.takeLast(8), byId("gemini"), k))
        for ((p, k) in stored()) out.add(Entry(p + ":" + k.takeLast(8), byId(p), k))
        return out
    }

    private fun validate(p: Prov, k: String): String? {
        val c = URL(if (p.id == "gemini") p.base + "/models?pageSize=1" else p.base + "/models").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 15000
            if (p.id == "gemini") c.setRequestProperty("x-goog-api-key", k) else c.setRequestProperty("Authorization", "Bearer $k")
            val code = c.responseCode
            return when { code in 200..299 -> null; code == 401 || code == 403 -> "the key is invalid or disabled ($code)"; code == 429 -> null; else -> "service error $code" }
        } finally { try { c.disconnect() } catch (_: Exception) { } }
    }

    /** A pasted key may come as KEY=abc, "abc", Bearer abc. Only the key itself is kept. */
    private fun clean(s: String): String {
        var t = s.trim().trim('"', '\'', '`')
        t = t.replace(Regex("^(?:export\\s+)?[A-Za-z_]*(?:KEY|TOKEN|SECRET)\\s*[=:]\\s*", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("^bearer\\s+", RegexOption.IGNORE_CASE), "")
        return t.trim().trim('"', '\'', '`')
    }

    fun addKey(raw: String, urlHint: String = "", cb: (AddResult) -> Unit) {
        Thread {
            val pieces = raw.trim().split(Regex("[\\s,;]+")).filter { it.isNotBlank() }.map { clean(it) }
            // a Cloudflare Account ID next to a token: join them
            val parts = if (pieces.size == 2 && CF_ID.matches(pieces[0]) && !CF_ID.matches(pieces[1])) listOf(pieces[0] + ":" + pieces[1])
                else if (pieces.size == 2 && CF_ID.matches(pieces[1]) && !CF_ID.matches(pieces[0])) listOf(pieces[1] + ":" + pieces[0]) else pieces
            if (parts.size <= 1) {
                val r = try { addNow(clean(raw), urlHint.trim()) } catch (e: Exception) { AddResult(false, "Could not add the key: ${e.message}") }
                cb(r)
            } else {
                var ok = 0; val msgs = ArrayList<String>()
                for (k in parts) {
                    val r = try { addNow(k, urlHint.trim()) } catch (e: Exception) { AddResult(false, "Could not add the key: ${e.message}") }
                    if (r.ok) ok++
                    msgs.add(k.take(5) + "...: " + r.msg)
                }
                cb(AddResult(ok > 0, "$ok of ${parts.size} keys added.\n" + msgs.joinToString("\n")))
            }
        }.start()
    }

    // keys whose service is not known yet: saved at once, and identified in the background (at start and on request)
    fun pending(): List<String> = try { JSONArray(sp.getString("pending", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } } catch (_: Exception) { emptyList() }
    private fun savePending(l: List<String>) { sp.edit().putString("pending", JSONArray(l.distinct()).toString()).apply() }

    private fun likely(key: String): List<String> = when {
        key.startsWith("csk-") -> listOf("https://api.cerebras.ai/v1")
        key.startsWith("xai-") -> listOf("https://api.x.ai/v1")
        key.startsWith("fw_") -> listOf("https://api.fireworks.ai/inference/v1")
        key.startsWith("hf_") -> listOf("https://router.huggingface.co/v1")
        key.startsWith("sk-") -> listOf("https://api.openai.com/v1", "https://api.deepseek.com/v1", "https://api.moonshot.ai/v1", "https://api.siliconflow.com/v1")
        Regex("^[0-9a-f]{64}$").matches(key) -> listOf("https://api.together.xyz/v1", "https://api.hyperbolic.xyz/v1")
        else -> emptyList()
    }

    /** Services that can be told from the first letters of the key alone (verified formats). */
    private fun baseForPrefix(k: String): String? = when {
        k.startsWith("vaaya_sk_") -> "https://vaaya.ai/api/llm/v1"
        else -> null
    }

    private fun finishAdd(p: Prov, k: String): AddResult {
        if (k in pending()) savePending(pending() - k)
        if (p.id == "gemini") Prefs.keysRaw = (Prefs.keysRaw + "\n" + k).trim() else saveStored(stored() + (p.id to k))
        val e = entries().first { it.key == k }
        val n = try { Catalog.fetch(e)?.size ?: 0 } catch (_: Exception) { 0 }
        Backup.saveAsync(true)
        val via = if (p.custom) (" via " + (try { URL(p.base).host } catch (_: Exception) { p.base })) else ""
        return AddResult(true, "${p.name} key added$via. $n model(s) available, best and fastest first." + if (n == 0) " (The model list will load automatically.)" else "")
    }

    /** Tries again to identify the keys that were saved without a known service. Returns how many were added. */
    fun retryPending(): Int {
        var added = 0
        for (k in pending()) {
            // "ACCOUNTID:TOKEN" kept from a Cloudflare attempt: check again
            val cfPair = Regex("^([0-9a-fA-F]{32}):(.+)$").find(k)
            if (cfPair != null) {
                val cb = cfBase(cfPair.groupValues[1]); val tok = cfPair.groupValues[2]
                val code = cfVerify(cb, tok)
                if (code != 401 && code != 403 && code != -1) {
                    saveStored(stored() + (registerCustom(cb).id to tok)); savePending(pending() - k)
                    try { entries().firstOrNull { it.key == tok }?.let { Catalog.fetch(it) } } catch (_: Exception) { }
                    added++
                }
                continue
            }
            if (entries().any { it.key == k }) { savePending(pending() - k); continue }
            val pre = baseForPrefix(k)
            if (pre != null) { saveStored(stored() + (registerCustom(pre).id to k)); savePending(pending() - k); try { entries().firstOrNull { it.key == k }?.let { Catalog.fetch(it) } } catch (_: Exception) { }; added++; continue }
            val cfAcc = if (k.startsWith("cfut_") || k.startsWith("cfat_") || k.startsWith("cfk_")) (try { cfDiscover(k) } catch (_: Exception) { null }) else null
            val base = (if (cfAcc != null && cfVerify(cfBase(cfAcc), k) !in listOf(401, 403, -1)) cfBase(cfAcc) else null) ?: detectBase(k, "") ?: continue
            val p = registerCustom(base)
            saveStored(stored() + (p.id to k))
            savePending(pending() - k)
            try { entries().firstOrNull { it.key == k }?.let { Catalog.fetch(it) } } catch (_: Exception) { }
            added++
        }
        if (added > 0) Backup.saveAsync(true)
        return added
    }

    private fun addNow(k: String, urlHint: String = ""): AddResult {
        if (k.length < 8 || k.any { it.isWhitespace() }) return AddResult(false, "The key looks invalid. Paste a single key without spaces.")
        if (entries().any { it.key == k }) return AddResult(false, "This key has already been added.")
        // keys that tell their service by their first letters are added at once
        baseForPrefix(k)?.let { if (urlHint.isBlank()) return finishAdd(registerCustom(it), k) }
        val cfPrefixed = k.startsWith("cfut_") || k.startsWith("cfat_") || k.startsWith("cfk_")
        // the box may hold a service NAME ("gemini key", "mistral") instead of an address: understand both
        var hint = urlHint.trim()
        var forced: Prov? = null
        // a 32-character Account ID typed in the box is for Cloudflare: it must not be mistaken for a service name
        val cfFromHint = Regex("(?<![0-9a-fA-F])[0-9a-fA-F]{32}(?![0-9a-fA-F])").find(hint)?.value
        if (cfFromHint == null && hint.isNotBlank() && !hint.contains('.') && !hint.contains('/')) {
            val core = hint.lowercase().replace(Regex("\\b(key|api|token|service|ki|ka)\\b"), " ").replace(Regex("\\s+"), " ").trim()
            forced = if (core.isEmpty()) null else list.firstOrNull { core.contains(it.id) || core.contains(it.name.lowercase().substringAfterLast(' ')) }
            if (forced != null) hint = ""
            else {
                val c = if (core.isEmpty()) null else serviceChoices().firstOrNull { core.contains(it.first.lowercase()) || it.first.lowercase().contains(core) }
                if (c == null) { hint = "" } else hint = c.second
            }
        }
        // Cloudflare Workers AI: "ACCOUNTID:TOKEN", or the account id in the address box, or a token whose account can be looked up
        var cfAccount: String? = null; var cfToken = k
        Regex("^([0-9a-fA-F]{32})[:|,;@]([A-Za-z0-9_\\-]{20,})$").find(k)?.let { cfAccount = it.groupValues[1]; cfToken = it.groupValues[2] }
        if (cfAccount == null) cfAccount = cfFromHint
        if (cfAccount == null && cfPrefixed && hint.isBlank()) cfAccount = try { cfDiscover(k) } catch (_: Exception) { null }
        if (cfAccount == null && (cfPrefixed || hint.lowercase().contains("cloudflare"))) {
            if (!cfPrefixed && !Regex("^[A-Za-z0-9_\\-]{40}$").matches(k)) return AddResult(false, "This does not look like a Cloudflare API token (they start with cfut_ or cfat_). Pick the service this key is really from.")
            cfAccount = try { cfDiscover(k) } catch (_: Exception) { null }
            if (cfAccount == null && cfPrefixed) { savePending(pending() + k) }
            if (cfAccount == null) return AddResult(cfPrefixed, (if (cfPrefixed) "Saved. " else "") + "This is a Cloudflare key. Cloudflare needs your Account ID too. Paste it as ACCOUNT_ID:TOKEN, or type the 32-character Account ID in the box below the key. (Cloudflare dashboard > Workers AI > Use REST API shows both.)")
        }
        if (cfAccount != null) {
            val base = cfBase(cfAccount!!)
            val (code, body) = cfChat(base, cfToken)
            if (code == 401 || code == 403) { savePending(pending() + (cfAccount!! + ":" + cfToken)); return AddResult(true, "Saved, but Cloudflare does not accept it yet (it is kept and re-checked automatically). " + cfExplain(cfAccount!!, cfToken, code, body)) }
            return finishAdd(registerCustom(base), cfToken)
        }
        val known = forced ?: (if (hint.isBlank()) list.firstOrNull { it.keyRx.matches(k) } else null)
        if (known != null) {
            // only a key the service itself calls invalid is refused; being offline never blocks adding
            val err = try { validate(known, k) } catch (_: Exception) { null }
            if (err != null && err.contains("invalid")) return AddResult(false, "${known.name} rejected the key: $err")
            return finishAdd(known, k)
        }
        val base = detectBase(k, hint)
        if (base != null) return finishAdd(registerCustom(base), k)
        if (hint.isNotBlank()) return AddResult(false, "The key did not work with $hint. Check the address and the key.")
        savePending(pending() + k)
        val cfNote = ""
        return AddResult(true, "Key saved. Jarvis does not recognise its service yet and keeps trying automatically; its models will appear on their own once it does.$cfNote" + traceSummary() + " Pick the service from the list, or type its name or address in the box below the key.", true)
    }

    fun remove(id: String) {
        val e = entries().firstOrNull { it.id == id } ?: return
        if (e.prov.id == "gemini") Prefs.keysRaw = KeyPool.all().filter { it != e.key }.joinToString("\n")
        else saveStored(stored().filter { !(it.first == e.prov.id && it.second == e.key) })
        Catalog.forget(id)
        Backup.saveAsync(true)
    }
}

/** Keeps only strong, chat-capable models (no tiny, embedding, speech, safety or image models). */
object ModelQuality {
    private val EXCL = Regex("embed|whisper|tts|speech|audio|guard|moderat|safety|rerank|ocr|image|diffusion|flux|stable-|sdxl|transcri|orpheus|playai|classif|retriev|parse|pii|lyria|veo|imagen|robot|nemoguard|clip|riva|bge|reward|genmol|molmim|esmfold|segment|fastpitch|studio|translate|vision-only", RegexOption.IGNORE_CASE)
    private val KNOWN = listOf("gpt-oss-120b" to 93, "deepseek-r1" to 92, "deepseek-v3" to 93, "deepseek-chat" to 90, "kimi-k2" to 93, "glm-4" to 88, "qwen3-coder" to 90, "qwen3-235b" to 91,
        "qwen3-max" to 92, "llama-4-maverick" to 88, "llama-3.1-405b" to 90, "llama-3.3-70b" to 85, "llama-4-scout" to 80, "nemotron-ultra" to 90, "nemotron-super" to 85, "mistral-large" to 86,
        "mistral-medium" to 84, "command-a" to 84, "minimax" to 88, "gemma-3-27b" to 66, "gemma-4-31b" to 72, "gpt-oss-20b" to 62)
    fun excluded(id: String) = EXCL.containsMatchIn(id)
    fun score(id: String): Int {
        val n = id.lowercase()
        for ((k, v) in KNOWN) if (n.contains(k)) return v
        val p = Regex("(\\d+(?:\\.\\d+)?)b").findAll(n).map { it.groupValues[1].toDoubleOrNull() ?: 0.0 }.maxOrNull() ?: 0.0
        var s = when { p >= 300 -> 92; p >= 100 -> 88; p >= 60 -> 80; p >= 30 -> 70; p >= 20 -> 58; p > 0 -> 40; else -> 55 }
        if (Regex("mini|small|nano|tiny|lite|instant|micro|-1b|-3b|-7b|-8b|-9b|-12b|-14b").containsMatchIn(n)) s -= 30
        return s.coerceIn(0, 100)
    }
    const val MIN = 65

    private val TOP = Regex("kimi-?k|glm-?[45]|deepseek-?(v3|v4|r1|reasoner|coder)|minimax-?m|qwen-?3[\\w.]*-?(coder|max|235b|480b)|qwen-?[4-9]|qwen3\\.\\d+-?(plus|max|coder)|devstral|codestral|claude|gpt-?5|gpt-?4\\.1|\\bo[34]\\b|grok-?[34]")
    private val GOOD = Regex("gpt-oss-120b|gemini-[\\w.-]*pro|llama-?4-?maverick|llama-?3\\.[13]-?(70|405)b|nemotron-?(ultra|super)|mistral-?(large|medium)|command-a|qwen-?3[\\w.]*-?(32b|30b|next|plus)|gemma-?[34]-?(27|31)b|magistral")
    private val OK = Regex("gemini-|gpt-oss-20b|llama-?3\\.3|qwen|deepseek|glm|kimi|mistral|nemotron")
    private val WEAK = Regex("lite|nano|(?<![a-z])mini|small|tiny|micro|instant|-1b|-3b|-7b|-8b|-9b|-12b|-14b|\\b(1|3|7|8)b\\b")

    /** How good a model is for writing and fixing code (higher = better). Used only for the builder and bug fixing. */
    fun coding(id: String): Int {
        val n = id.lowercase()
        var s = when { TOP.containsMatchIn(n) -> 70; GOOD.containsMatchIn(n) -> 50; OK.containsMatchIn(n) -> 20; else -> 0 }
        if (n.contains("gemini") && !n.contains("pro")) s = minOf(s, 40)
        if (WEAK.containsMatchIn(n)) s -= 90
        return s
    }
}

/** Which models each key can use. Fetched from the service, filtered, cached for 12 hours. */
object Catalog {
    private val sp get() = JarvisApp.app.getSharedPreferences("catalog", 0)
    private val mem = ConcurrentHashMap<String, List<Providers.M>>()

    private fun ver(n: String): Double = if (n.contains("latest")) 20.0 else Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    fun geminiModels(): List<Providers.M> =
        Models.order(Kind.COMPLEX).distinct().filter { !Regex("lite|8b|nano").containsMatchIn(it) }.map { n ->
            val pro = n.contains("pro")
            Providers.M(n, (if (pro) 88 else 78) + minOf(ver(n), 10.0).toInt(), if (pro) 0.35 else 0.75)
        }.sortedByDescending { it.score }

    fun models(e: Providers.Entry): List<Providers.M> {
        if (e.prov.id == "gemini") return geminiModels()
        mem[e.id]?.let { return it }
        val l = sp.getString("m_" + e.id, null)?.let { parse(it) } ?: emptyList()
        mem[e.id] = l
        return l
    }

    private fun parse(s: String): List<Providers.M> = try {
        val a = JSONArray(s)
        (0 until a.length()).map { val o = a.getJSONObject(it); Providers.M(o.getString("i"), o.getInt("s"), o.getDouble("v")) }
    } catch (_: Exception) { emptyList() }

    fun forget(id: String) { mem.remove(id); sp.edit().remove("m_$id").remove("t_$id").apply() }

    fun refreshAll() {
        Thread {
            try { Providers.recheckOnce() } catch (_: Exception) { }
            for (e in Providers.entries()) {
                if (e.prov.id == "gemini") continue
                val age = System.currentTimeMillis() - sp.getLong("t_" + e.id, 0L)
                if (age > 12 * 3600_000L || models(e).isEmpty()) try { fetch(e) } catch (_: Exception) { }
            }
        }.start()
    }

    /** Cloudflare has no /models on its OpenAI address; its text models come from the account's model search. */
    private fun fetchCloudflare(e: Providers.Entry): List<Providers.M>? {
        val url = e.prov.base.removeSuffix("/ai/v1") + "/ai/models/search?per_page=100&task=Text%20Generation"
        val c = URL(url).openConnection() as HttpURLConnection
        val txt: String
        try {
            c.connectTimeout = 10000; c.readTimeout = 20000; c.setRequestProperty("Authorization", "Bearer " + e.key)
            if (c.responseCode !in 200..299) return null
            txt = c.inputStream.bufferedReader().use { it.readText() }
        } finally { try { c.disconnect() } catch (_: Exception) { } }
        val arr = JSONObject(txt).optJSONArray("result") ?: return null
        val out = ArrayList<Providers.M>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val name = m.optString("name"); if (!name.startsWith("@cf/") || ModelQuality.excluded(name)) continue
            val task = m.optJSONObject("task")?.optString("name").orEmpty()
            if (task.isNotBlank() && !task.contains("Text Generation", true)) continue
            out.add(Providers.M(name, ModelQuality.score(name), e.prov.speed))
        }
        out.sortByDescending { it.score }
        val a = JSONArray(); out.forEach { a.put(JSONObject().put("i", it.id).put("s", it.score).put("v", it.speed)) }
        sp.edit().putString("m_" + e.id, a.toString()).putLong("t_" + e.id, System.currentTimeMillis()).apply()
        mem[e.id] = out
        return out
    }

    /** Services whose model list cannot be read from an address: a short fixed list of their known models. */
    private fun fallbackModels(e: Providers.Entry): List<Providers.M>? =
        if (e.prov.base.contains("vaaya.ai")) listOf(Providers.M("vaaya/free", 70, e.prov.speed)) else null

    fun fetch(e: Providers.Entry): List<Providers.M>? {
        val r = try { fetchGeneric(e) } catch (_: Exception) { null }
        if (!r.isNullOrEmpty()) return r
        val fb = fallbackModels(e) ?: return r
        val a = JSONArray(); fb.forEach { a.put(JSONObject().put("i", it.id).put("s", it.score).put("v", it.speed)) }
        sp.edit().putString("m_" + e.id, a.toString()).putLong("t_" + e.id, System.currentTimeMillis()).apply()
        mem[e.id] = fb
        return fb
    }

    private fun fetchGeneric(e: Providers.Entry): List<Providers.M>? {
        if (e.prov.id == "gemini") return geminiModels()
        if (Providers.isCloudflare(e.prov.base)) return fetchCloudflare(e)
        val c = URL(e.prov.base + "/models").openConnection() as HttpURLConnection
        val txt: String
        try {
            c.connectTimeout = 10000; c.readTimeout = 20000
            c.setRequestProperty("Authorization", "Bearer " + e.key)
            if (c.responseCode !in 200..299) return null
            txt = c.inputStream.bufferedReader().use { it.readText() }
        } finally { try { c.disconnect() } catch (_: Exception) { } }
        val arr = (if (txt.trimStart().startsWith("[")) JSONArray(txt) else JSONObject(txt).let { it.optJSONArray("data") ?: it.optJSONArray("models") }) ?: return null
        val out = ArrayList<Providers.M>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val id = m.optString("id").ifBlank { m.optString("name") }; if (id.isBlank() || ModelQuality.excluded(id)) continue
            if (e.prov.base.contains("opencode.ai", true)) {
                // OpenCode: only the free models are ever listed, so a key can never spend money
                val low = id.lowercase()
                if (!(low.endsWith("-free") || low == "big-pickle") || Regex("embed|image|video|jev|bge").containsMatchIn(low)) continue
            }
            if (e.prov.id == "openrouter") {
                val pr = m.optJSONObject("pricing")
                val zero = { v: String? -> v == null || v == "0" || v == "0.0" || v == "0.00" }
                val free = id.endsWith(":free") || (pr != null && pr.has("prompt") && zero(pr.optString("prompt")) && zero(pr.optString("completion")))
                if (!free) continue
                val outm = m.optJSONObject("architecture")?.optJSONArray("output_modalities")
                if (outm != null && (0 until outm.length()).none { outm.getString(it) == "text" }) continue
            }
            val sc = ModelQuality.score(id)
            // every chat model is listed; the ranking puts the best and fastest first
            val big = Regex("120b|235b|405b|671b|r1").containsMatchIn(id.lowercase())
            out.add(Providers.M(id, sc, if (big) e.prov.speed - 0.1 else e.prov.speed))
        }
        out.sortByDescending { it.score }
        val a = JSONArray(); out.forEach { a.put(JSONObject().put("i", it.id).put("s", it.score).put("v", it.speed)) }
        sp.edit().putString("m_" + e.id, a.toString()).putLong("t_" + e.id, System.currentTimeMillis()).apply()
        mem[e.id] = out
        return out
    }
}

/** Remembers which key/model combinations are out of quota or not free, so the next one is chosen instantly without a network call. */
object Health {
    private val sp get() = JarvisApp.app.getSharedPreferences("route_health", 0)
    private val until = ConcurrentHashMap<String, Long>()
    private fun now() = System.currentTimeMillis()
    fun untilOf(id: String): Long = until[id] ?: sp.getLong("h_$id", 0L).also { if (it > 0) until[id] = it }
    fun cooling(id: String): Boolean = untilOf(id) > now()
    fun hidden(id: String): Boolean = sp.getLong("hide_$id", 0L) > now()
    fun cool(id: String, ms: Long) { val t = now() + ms; until[id] = t; if (ms >= 600_000L) sp.edit().putLong("h_$id", t).apply() }
    fun hide(id: String, ms: Long) { sp.edit().putLong("hide_$id", now() + ms).apply(); cool(id, ms) }
}
