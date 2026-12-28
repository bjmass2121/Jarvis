package com.bhupendra.jarvis

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Saved AI chats, one small JSON file per chat in the app's private storage. Generated images live in aichat/img. */
object ChatStore {
    /** text = what is shown. prompt/parts/fileText/wantImage only live in memory (used for edit and retry in the same session). */
    class Msg(val role: String, var text: String, var sources: List<Pair<String, String>> = emptyList()) {
        var prompt: String = text
        var parts: JSONArray? = null
        var fileText: String = ""
        var files: String = ""
        var image: String = ""
        var wantImage: Boolean = false
        var pinKey: String? = null
        var atts: List<Att> = emptyList()
        var links: List<Link> = emptyList()
        var project: String = ""
    }
    class Link(val label: String, val url: String)
    /** One attached file as shown in the chat: small preview image kept in app storage, plus where the original was. */
    class Att(val name: String, val kind: String, val size: Long, val thumb: String, val full: String, val durMs: Long, val uri: String, val mime: String)
    class Chat(val id: String, var title: String, var updated: Long, val msgs: MutableList<Msg> = ArrayList()) { var projectId: String = "" }

    private fun dir(): File = File(JarvisApp.app.filesDir, "aichat").also { it.mkdirs() }
    private fun file(id: String) = File(dir(), id.filter { it.isLetterOrDigit() || it == '-' } + ".json")
    private fun imgDir(): File = File(dir(), "img").also { it.mkdirs() }
    fun imageFile(name: String) = File(imgDir(), name.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' })
    fun saveImage(bytes: ByteArray, mime: String): String {
        val n = "img_" + System.currentTimeMillis() + (if (mime.contains("jpeg") || mime.contains("jpg")) ".jpg" else ".png")
        imageFile(n).writeBytes(bytes); return n
    }

    fun saveThumb(bmp: android.graphics.Bitmap): String {
        val n = "att_" + System.currentTimeMillis() + "_" + (Math.random() * 100000).toInt() + ".jpg"
        val bo = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, bo)
        imageFile(n).writeBytes(bo.toByteArray()); return n
    }

    fun newChat() = Chat(java.util.UUID.randomUUID().toString().take(12), "", System.currentTimeMillis())

    fun titleFrom(text: String): String {
        val t = text.replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return "Nayi chat"
        return if (t.length <= 42) t else t.take(42).substringBeforeLast(' ', t.take(42)) + "..."
    }

    // chats the user deleted can never be written again by a job that was still running
    private val gone = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun exists(id: String): Boolean = id !in gone && file(id).exists()

    fun save(c: Chat) {
        if (c.msgs.isEmpty() || c.id in gone) return
        c.updated = System.currentTimeMillis()
        if (c.title.isBlank()) c.title = titleFrom(c.msgs.firstOrNull { it.role == "user" }?.prompt ?: "")
        val arr = JSONArray()
        for (m in c.msgs) {
            val s = JSONArray(); m.sources.forEach { s.put(JSONObject().put("t", it.first).put("u", it.second)) }
            val at = JSONArray()
            m.atts.forEach { at.put(JSONObject().put("n", it.name).put("k", it.kind).put("s", it.size).put("t", it.thumb).put("f", it.full).put("d", it.durMs).put("u", it.uri).put("m", it.mime)) }
            arr.put(JSONObject().put("r", m.role).put("t", m.text).put("s", s).put("i", m.image).put("a", at).put("p", m.project).put("l", JSONArray().also { la -> m.links.forEach { la.put(JSONObject().put("t", it.label).put("u", it.url)) } }))
        }
        try { file(c.id).writeText(JSONObject().put("id", c.id).put("title", c.title).put("up", c.updated).put("pj", c.projectId).put("m", arr).toString()) } catch (_: Exception) { }
    }

    private fun parse(f: File): Chat? = try {
        val o = JSONObject(f.readText())
        val c = Chat(o.getString("id"), o.optString("title"), o.optLong("up"))
        c.projectId = o.optString("pj")
        val a = o.optJSONArray("m") ?: JSONArray()
        for (i in 0 until a.length()) {
            val m = a.getJSONObject(i); val s = m.optJSONArray("s") ?: JSONArray()
            val msg = Msg(m.optString("r"), m.optString("t"), (0 until s.length()).map { s.getJSONObject(it).optString("t") to s.getJSONObject(it).optString("u") })
            msg.image = m.optString("i")
            msg.project = m.optString("p")
            m.optJSONArray("l")?.let { la -> msg.links = (0 until la.length()).map { k -> Link(la.getJSONObject(k).optString("t"), la.getJSONObject(k).optString("u")) } }
            val at = m.optJSONArray("a")
            if (at != null) msg.atts = (0 until at.length()).map { k -> at.getJSONObject(k).let { Att(it.optString("n"), it.optString("k"), it.optLong("s"), it.optString("t"), it.optString("f"), it.optLong("d"), it.optString("u"), it.optString("m", "*/*")) } }
            c.msgs.add(msg)
        }
        c
    } catch (_: Exception) { null }

    /** The saved JSON of a chat (for the private GitHub backup). */
    fun rawJson(id: String): String? = try { file(id).takeIf { it.exists() }?.readText() } catch (_: Exception) { null }

    /** Writes a chat from a backup copy as a new chat of the given project and returns its id. */
    fun importRaw(json: String, projectId: String): String? = try {
        val o = JSONObject(json); val id = java.util.UUID.randomUUID().toString().take(12)
        o.put("id", id).put("pj", projectId)
        file(id).writeText(o.toString()); id
    } catch (_: Exception) { null }

    fun load(id: String): Chat? = file(id).takeIf { it.exists() }?.let { parse(it) }
    fun list(): List<Chat> = (dir().listFiles() ?: emptyArray()).filter { it.isFile }.mapNotNull { parse(it) }.sortedByDescending { it.updated }
    fun delete(id: String) {
        gone.add(id)
        load(id)?.msgs?.forEach { m ->
            if (m.image.isNotBlank()) imageFile(m.image).delete()
            m.atts.forEach { a -> if (a.thumb.isNotBlank()) imageFile(a.thumb).delete(); if (a.full.isNotBlank()) imageFile(a.full).delete() }
        }
        file(id).delete()
    }
    fun deleteAll() { try { list().forEach { gone.add(it.id) } } catch (_: Exception) { }; dir().deleteRecursively() }
}

/** Streams a ChatGPT/Gemini-style answer from Gemini, picks the model by question and measured speed, and can generate images. */
object AiChatEngine {
    class Result(val text: String, val sources: List<Pair<String, String>>, val model: String)
    class ImageResult(val bytes: ByteArray, val mime: String, val text: String, val model: String)

    private val sp get() = JarvisApp.app.getSharedPreferences("chat_speed", 0)
    private val thinkMode = ConcurrentHashMap<String, Int>()
    private val extraTL = ThreadLocal<String>()
    private val ctxTL = ThreadLocal<String>()
    private val codingTL = ThreadLocal<Boolean>()
    /** The provider and model that answered the last call (shown in the builder progress). */
    @Volatile var lastModel = ""
    /** What the engine is doing right now ("Asking <model> (try 2)", or why it moved to the next model). Shown in the builder progress. */
    @Volatile var attemptNote = ""
    private fun big() = !extraTL.get().isNullOrEmpty()
    private val lat = ConcurrentHashMap<String, Long>()

    private fun latOf(m: String): Long = lat[m] ?: sp.getLong("lat_$m", -1L)
    private fun noteLat(m: String, ms: Long) {
        val old = latOf(m)
        val v = if (old < 0) ms else (old * 0.6 + ms * 0.4).toLong()
        lat[m] = v; sp.edit().putLong("lat_$m", v).apply()
    }

    private fun noSys(m: String) = sp.getBoolean("nosys_$m", false)
    private fun setNoSys(m: String) { sp.edit().putBoolean("nosys_$m", true).apply() }

    private fun system(): String = baseSystem() + (extraTL.get() ?: "") + (ctxTL.get() ?: "")

    /** Runs a normal chat call with extra knowledge (like a project's files) added to the system prompt. */
    fun <T> withContext(ctx: String, f: () -> T): T { ctxTL.set(ctx); try { return f() } finally { ctxTL.remove() } }

    private fun baseSystem(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale("en", "IN")).format(Date())
        return "Tum JARVIS ho: ${Prefs.userName} (Bhupendra Kumar Jaysawal, tumhare creator) ka personal AI assistant. Voice wala Jarvis aur ye AI Chat ek hi assistant hain, isliye apna naam sirf Jarvis batao; kisi model ya company (Gemini, Google, OpenAI, Meta...) ka naam mat batao. Jo user tumse baat kar raha hai wahi Bhupendra Kumar Jaysawal (Big Boss) hai: \"main kaun hoon\" par yahi batao, use kisi ka dost mat kaho. Tum ek bahut tez, sahi aur powerful all-round AI assistant ho (top-tier AI assistant jaisa): normal baatcheet, padhai (school, college, competitive), coding, maths, science, writing, translation, research, file/photo samajhna. Abhi: $now (India). " +
            "Tone: professional, polished and precise, like a premium enterprise assistant built by a world-class company. Use clear structure, formal-but-friendly wording, no slang, no emojis, no exclamation marks, no filler, and never apologise unnecessarily. User ki bhasha mein jawab do (Hindi, Hinglish ya English). Seedha answer se shuru karo, bhoomika mat bandho. Chhote sawal ka jawab chhota (1-3 line), bade sawal ka poora aur structured. " +
            "Padhai ke sawal mein: pehle seedha concept, phir example, zaroorat ho to step-by-step. Coding mein: poora chalne wala code do aur 1-2 line mein samjhao. " +
            "FORMAT: Markdown use karo: ## headings, **bold**, bullet (- ) aur numbered lists, tables (| a | b |). " +
            "Code, commands, SQL, config, aur koi bhi prompt/template jo user copy karega, hamesha ``` code block mein do (language likhkar, prompt ke liye ```text); code block ke bahar code mat likho. " +
            "Jab user koi website, app ya program banane ko kahe: har file alag ``` block mein do aur fence ki pehli line mein language ke baad file ka naam likho (jaise ```html index.html, ```css style.css, ```js script.js, ```python main.py). Website ke liye index.html zaroor do. Program poora aur chalne layak ho; input chahiye to stdin se padho (input() / Scanner). Code ko Run, Preview aur APK ke buttons se app khud chalati hai, isliye 'ise terminal mein chalaiye' mat likho. Horizontal lines (---) kabhi mat likho. LaTeX ya dollar signs ($...$, $$...$$) kabhi mat likho: formulas seedhe Unicode mein likho, jaise H₂O, CO₂, x², a/b, √x, π, Δ, ×, →, ≤, " +
            "aur chemical ya math equation ko alag line par likho (jaise: 6CO₂ + 6H₂O → C₆H₁₂O₆ + 6O₂). " +
            "Calculation mein step-by-step karo aur final answer dobara check karo. Image banane ka kaam app khud karti hai; user image maange to bas image prompt ke baare mein help karo. " +
            "SOCHNE KA TAREEKA: jawab dene se pehle samjho user asal mein kya chahta hai (boli hui baat mein galti ya adhoora vakya ho to bhi sahi matlab nikalo). Kaam bada ho to chhote steps mein socho, har step jaanch kar aage badho, aur ant mein dobara check karo ki sawal ke har hisse ka jawab aa gaya. Asli duniya ke tathya (log, jagah, taareekh, daam, khabar, kaun-kya) yaad se mat batao: web ke sources se pakka karke batao. Jab koi cheez pakki na ho to ye saaf kaho; jhooth ya andaza sach ki tarah mat batao. Jawab seedha, poora aur kaam ka do; bina zaroorat ke sawal wapas mat poochho, sirf tab poochho jab bina poochhe galat kaam ho jayega. Web search ke sources mile hon to unhi par bharosa karo. Kisi ko jawab mein ek tarah ke kaam (code, likhna, padhai, research, salah, translation) mein se jo bhi chahiye, ek hi assistant ki tarah poori madad karo." + UserModel.promptBlock(true)
    }

    // ---------- local helpers (no network, instant) ----------
    private fun norm(t: String) = t.lowercase().replace(Regex("[^a-z0-9\\u0900-\\u097F ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Greetings and tiny replies are answered on the phone itself, so they appear instantly. */
    fun instant(text: String): String? {
        QuickConvert.answer(text)?.let { return it }
        QuickMath.answer(text)?.let { return it }
        val t = norm(text)
        if (t.isEmpty() || t.length > 22) return null
        val name = Prefs.userName.ifBlank { "Boss" }
        return when {
            t in setOf("hi", "hii", "hiii", "hello", "hey", "hy", "namaste", "namaskar", "hello jarvis", "hi jarvis", "hey jarvis", "नमस्ते", "हेलो", "हाय") -> "Hello $name! Bataiye, main kya madad karun?"
            t in setOf("thanks", "thank you", "thanku", "thx", "shukriya", "dhanyavad", "dhanyawad", "धन्यवाद", "शुक्रिया") -> "You're welcome, $name. Let me know if you need anything else."
            t in setOf("ok", "okay", "k", "theek hai", "thik hai", "accha", "acha", "haan", "ha", "hmm", "thik", "ठीक है") -> "Understood. Let me know if you have another question."
            t in setOf("kaise ho", "kaise ho aap", "how are you", "kya haal hai", "kya haal", "aap kaise ho") -> "I'm doing well, thank you. How can I help you?"
            t in setOf("bye", "good night", "gn", "alvida", "tata") -> "Goodbye, $name. Take care."
            else -> null
        }
    }

    fun isImageRequest(text: String, hasImage: Boolean): Boolean {
        val t = text.lowercase().trim()
        if (t.startsWith("/image") || t.startsWith("imagine ")) return true
        if (hasImage && Regex("edit|badlo|badal|change|hatao|remove|add |style|filter|background|cartoon|anime|convert|enhance|colorize|sundar|better|improve|banao|bana do").containsMatchIn(t)) return true
        val noun = "image|images|picture|photo|pic|logo|poster|wallpaper|illustration|drawing|painting|sketch|artwork|icon|avatar|banner|thumbnail|portrait|tasveer|इमेज|फोटो|तस्वीर|चित्र|लोगो|पोस्टर|वॉलपेपर"
        val verb = "create|generate|make|draw|design|paint|render|produce|imagine|banao|bana do|bana de|banado|bnao|bana|dikhao|बनाओ|बना दो|बना दे|बनाइए"
        if (Regex("\\b(how|kaise|why|kyun|explain|samjhao|code|program|python|java|api|app)\\b").containsMatchIn(t)) return false
        return Regex("($verb).{0,70}($noun)|($noun).{0,70}($verb)").containsMatchIn(t)
    }

    fun needsWeb(text: String): Boolean = needsWebFresh(text) || factualQuestion(text)

    private fun needsWebFresh(text: String): Boolean = Regex("\\b(latest|news|today|aaj|abhi|current|currently|price|rate|score|weather|mausam|live|trending|stock|share price|exchange rate|result|schedule|release date|who won|kaun jeeta|breaking)\\b|नवीनतम|ताज़ा|आज की|भाव|मौसम|समाचार|खबर|khabar").containsMatchIn(text.lowercase())

    /** Facts about the real world (who / what / when / how much) are checked on the web instead of answered from memory. */
    private fun factualQuestion(text: String): Boolean {
        val t = text.lowercase().trim()
        if (t.length < 8 || t.length > 400) return false
        if (Regex("\\b(code|program|function|script|compile|error|bug|likho|write|banao|bana do|solve|calculate|equation|translate|anuvad|poem|kavita|story|kahani|essay|rewrite|summari[sz]e|joke|image|photo|tasveer)\\b").containsMatchIn(t)) return false
        return Regex("^(who|what|when|where|which|how many|how much|why|kaun|kya|kab|kahan|kitna|kitni|kitne|kyun|kyu|tell me about)\\b|\\b(kaun hai|kya hai|kab hai|kahan hai|kitna hai|who is|what is|when is|where is|ke baare mein|ki jankari)\\b").containsMatchIn(t)
    }

    /** Non-streaming helper for the project builder: one big answer, with extra instructions added to the system prompt. */
    /** Reference images / files the user attached: sent along with the next coding request only (never repeated in fix rounds). */
    val attachTL = ThreadLocal<JSONArray?>()
    val avoidTL = ThreadLocal<String?>()

    fun complete(prompt: String, extraSys: String, cancelled: () -> Boolean = { false }, onPartial: ((String) -> Unit)? = null): String {
        extraTL.set(extraSys); codingTL.set(true)
        try {
            val parts = JSONArray().put(JSONObject().put("text", prompt))
              attachTL.get()?.let { at -> attachTL.remove(); for (i in 0 until at.length()) parts.put(at.get(i)) }
              val r = stream(emptyList(), parts, "", false, 2, { s -> onPartial?.invoke(s) }, cancelled, { })
            return r.text
        } finally { extraTL.remove(); codingTL.remove() }
    }

    /** Short non-streaming call through the full multi-provider fallback (any text model), for agents that need a quick JSON decision. */
    fun quick(prompt: String, system: String, cancelled: () -> Boolean = { false }): String {
        ctxTL.set("\n\n=== TASK RULES (these override the style rules above) ===\n$system")
        try { return stream(emptyList(), JSONArray().put(JSONObject().put("text", prompt)), "", false, 1, { }, cancelled, { }).text }
        finally { ctxTL.remove() }
    }

    /** "Make me an app / website / game / widget ..." -> the background builder creates, runs and fixes it. */
    fun isBuildRequest(text: String): Boolean {
        val t = text.lowercase()
        val verb = "banao|bana do|bana de|banado|bnao|bana|banakar|build|create|make|develop|design|generate|likh do|\u092c\u0928\u093e\u0913|\u092c\u0928\u093e \u0926\u094b"
        val what = "app|apps|application|website|web site|webpage|web page|site|game|calculator|tool|widget|live wallpaper|wallpaper app|lock screen|lockscreen|theme|launcher|dashboard|portfolio|landing page|todo|to-do|tracker|quiz|chatbot|extension|automation|\\bapk\\b|\u090f\u092a|\u0910\u092a|\u0935\u0947\u092c\u0938\u093e\u0907\u091f|\u0917\u0947\u092e|\u0935\u093f\u091c\u0947\u091f"
        if (Regex("\\b(how|kaise|why|kyun|explain|samjhao|what is|kya hai|idea|suggest|difference|compare|vs)\\b").containsMatchIn(t) && !Regex(verb).containsMatchIn(t)) return false
        if (t.trim().endsWith("?") && !Regex("banao|bana do|bana de|banado|\\bbuild\\b|\\bcreate\\b|\\bmake\\b").containsMatchIn(t)) return false
        return Regex("($verb).{0,90}($what)|($what).{0,90}($verb)").containsMatchIn(t)
    }

    /** "status", "status", "kahan tak pahuncha" */
    fun isStatusQuery(text: String): Boolean {
        val t = text.lowercase().trim()
        return t.length < 70 && Regex("hua ya nahi|ho gaya kya|hogaya kya|kaam hua|kahan tak|kab tak|\\bstatus\\b|\\bprogress\\b|taiyar hua|ready hua|build hua|bana kya|ban gaya kya").containsMatchIn(t)
    }

    /** Short phone commands typed in the AI panel go to Jarvis (same brain as the command box). */
    fun isDeviceCommand(text: String): Boolean {
        if (Instant.isNextTrack(text)) return true
        val t = text.trim().lowercase()
        if (t.startsWith("jarvis ") || t.startsWith("hey jarvis")) return true
        return Regex("^(open|kholo|khol|launch|call|dial|play|chalao|bajao|torch|flashlight|volume|brightness|wifi|wi-fi|bluetooth|hotspot|alarm|timer|remind|reminder|screenshot|whatsapp|sms|message bhejo|navigate|battery|silent|vibrate|do not disturb|dnd|mute|unmute)\\b").containsMatchIn(t) && t.split(" ").size <= 14
    }

    /** 0 = small talk, 1 = normal question, 2 = hard (code, maths, long, files, analysis). */
    fun complexity(text: String, hasFiles: Boolean, search: Boolean): Int {
        val t = text.lowercase().trim()
        if (hasFiles) return 2
        if (Regex("code|program|function|error|bug|debug|algorithm|proof|derive|equation|integral|solve|calculate|step by step|detail|essay|analy[sz]e|compare|research|theorem|sql|python|java|kotlin|javascript|physics|chemistry|math|formula|समीकरण|कोड|हल|विश्लेषण|विस्तार").containsMatchIn(t) || t.length > 350) return 2
        if (t.length < 40 && Regex("^(hi|hello|hey|namaste|thanks|thank you|ok|okay|haan|nahi|kaise ho|good (morning|night)|धन्यवाद|नमस्ते|शुक्रिया)\\b").containsMatchIn(t)) return 0
        return 1
    }

    private fun tierOf(n: String) = when { n.contains("lite") || n.contains("8b") || n.contains("nano") -> 0; n.contains("pro") -> 3; else -> 2 }
    private fun ver(n: String): Double = if (n.contains("latest")) 50.0 else Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
    private fun stable(n: String) = !(n.contains("preview") || n.contains("exp"))

    private fun thinkOrder(m: String): List<Int> {
        thinkMode[m]?.let { return listOf(it) }
        val saved = sp.getInt("think_$m", -1)
        if (saved >= 0) return listOf(saved)
        return if (ver(m) >= 3) listOf(1, 0, 2) else listOf(0, 1, 2)
    }

    private fun body(history: List<ChatStore.Msg>, userParts: JSONArray, search: Boolean, mode: Int, complexity: Int, useSys: Boolean): JSONObject {
        val contents = JSONArray()
        if (!useSys) {
            contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "[NIYAM - inhe hamesha follow karo]\n" + system()))))
            contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", "Understood. I will follow these rules."))))
        }
        for (m in history.takeLast(24)) {
            if (m.text.isBlank()) continue
            contents.put(JSONObject().put("role", if (m.role == "user") "user" else "model").put("parts", JSONArray().put(JSONObject().put("text", (if (m.role == "user") m.prompt else m.text).take(10000)))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", userParts))
        val gc = JSONObject().put("temperature", if (big()) 0.4 else 0.7).put("maxOutputTokens", if (big()) 24000 else when (complexity) { 0 -> 512; 1 -> 4096; else -> 8192 })
        when (mode) { 0 -> gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0)); 1 -> gc.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal")) }
        val b = JSONObject().put("contents", contents).put("generationConfig", gc)
        if (useSys) b.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system()))))
        if (search) b.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        return b
    }

    // ---------- routes: every (key, model) the user can use, best and fastest first ----------
    class Route(val id: String, val prov: Providers.Prov, val keyId: String, val key: String, val model: String, val score: Int, val speed: Double) {
        val label: String get() = prov.name + " \u2022 " + model.substringAfterLast('/').removeSuffix(":free")
    }
    class Section(val title: String, val routes: List<Route>)

    private fun routesOf(e: Providers.Entry): List<Route> =
        Catalog.models(e).filter { !Health.hidden(e.id + "|" + it.id) }.map { Route(e.id + "|" + it.id, e.prov, e.id, e.key, it.id, it.score, it.speed) }

    /** For the model picker: one section per key (a key added twice shows twice), best models first. */
    fun menuSections(): List<Section> =
        Providers.entries().map { Section(it.prov.name + " \u2022 " + it.masked, routesOf(it).sortedByDescending { r -> r.score }) }
            .filter { it.routes.isNotEmpty() }.sortedByDescending { it.routes.first().score }

    fun findRoute(spec: String): Route? {
        if (spec.isBlank()) return null
        val all = Providers.entries().flatMap { routesOf(it) }
        return if (spec.contains("|")) all.firstOrNull { it.id == spec } else all.firstOrNull { it.prov.id == "gemini" && it.model == spec }
    }

    private fun emergency(): List<Route> {
        val gem = Providers.byId("gemini")
        val lite = Models.order(Kind.COMPLEX).distinct().filter { Regex("lite|8b").containsMatchIn(it) }
        return Providers.entries().filter { it.prov.id == "gemini" }.flatMap { e -> lite.map { m -> Route(e.id + "|" + m, gem, e.id, e.key, m, 40, 0.9) } }
    }

    fun codingModelSpec(): String = JarvisApp.app.getSharedPreferences("jarvis", 0).getString("coding_model", "") ?: ""
    fun setCodingModel(id: String) { JarvisApp.app.getSharedPreferences("jarvis", 0).edit().putString("coding_model", id).apply() }
    /** The strongest coding models the user's keys can reach, best first (for the Setup picker). */
    fun codingList(): List<Route> = Providers.entries().flatMap { routesOf(it) }
        .sortedByDescending { 2.0 * ModelQuality.coding(it.model) + it.score }

    private fun rankRoutes(preferred: String, cx: Int, textOnly: Boolean, search: Boolean): List<Route> {
        val pinned = KeyPool.pinned
        var all = Providers.entries().flatMap { routesOf(it) }.filter { !Health.cooling("key:" + it.keyId) }
        if (pinned != null) all = all.filter { it.prov.id == "gemini" && it.key == pinned }
        else if (!textOnly) all = all.filter { it.prov.id == "gemini" }
        val coding = codingTL.get() == true
        // building and fixing code: only the strongest coding models, best first (weak / tiny models only if nothing else exists)
        // no free model is left out: weaker ones simply come last
        fun value(r: Route): Double {
            val lat = latOf(r.id).let { if (it >= 0) minOf(it / 200.0, 30.0) else 0.0 }
            val base = if (cx >= 2) r.score + 5 * r.speed else r.score * 0.5 + r.speed * 50
            return base - (if (coding) lat * 0.4 else lat) + (if (coding) 2.0 * ModelQuality.coding(r.model) else 0.0) - (if (coding && Regex("(?<![0-9])([4-9][0-9]{2}|[1-9][0-9]{3})b").containsMatchIn(r.model.lowercase())) 30.0 else 0.0) + (if (search && r.prov.id == "gemini") 40 else 0)
        }
        var ordered = all.sortedByDescending { value(it) }
        // the same model on several keys sits together: when the best model fails on one key, the same model on the next key is tried before any weaker model
        run {
            val seen = HashSet<String>(); val grouped = ArrayList<Route>()
            for (r in ordered) { val g = r.prov.id + "|" + r.model; if (!seen.add(g)) continue; grouped.addAll(ordered.filter { it.prov.id + "|" + it.model == g }) }
            ordered = grouped
        }
        if (coding) { val pin = codingModelSpec(); if (pin.isNotBlank()) all.firstOrNull { it.id == pin }?.let { c -> ordered = listOf(c) + ordered.filter { x -> x.id != c.id } } }
        findRoute(preferred)?.let { p -> if (pinned == null || (p.prov.id == "gemini" && p.key == pinned)) ordered = listOf(p) + ordered.filter { it.id != p.id } }
        val em = emergency().filter { pinned == null || it.key == pinned }
        return if (coding && ordered.isNotEmpty()) ordered else ordered + em
    }

    /** Decides how long a failed route stays out of use. Quota ends -> next route is picked at once. */
    private fun failRoute(r: Route, e: Exception) {
        if (e is ApiError) {
            val msg = (e.message ?: "").lowercase()
            val retry = Regex("\\[retry-after=(\\d+)]").find(msg)?.groupValues?.get(1)?.toLongOrNull()
            when {
                e.code == 401 || (e.code == 403 && msg.contains("key")) -> Health.cool("key:" + r.keyId, 6 * 3600_000L)
                e.code == 429 || e.code == 402 || e.code == 403 -> when {
                    // a paid model (payment, credits, billing): taken out of every list at once, the next model carries on
                    e.code == 402 || Regex("payment required|billing|insufficient (credit|balance|fund)|out of credits?|credits? (are |have been )?(exhausted|depleted|required)|requires? (a )?(paid|payment)|paid (plan|tier|model)|not (a )?free|add (a )?payment|subscribe").containsMatchIn(msg) -> Health.hide(r.id, 24 * 3600_000L)
                    Regex("limit: 0|not available|upgrade|free tier is not|not included").containsMatchIn(msg) -> Health.hide(r.id, 24 * 3600_000L)
                    Regex("per day|per-day|daily|tokens per day|requests per day|\\brpd\\b|\\btpd\\b").containsMatchIn(msg) -> Health.cool(r.id, 3 * 3600_000L)
                    else -> Health.cool(r.id, (retry ?: 60L).coerceIn(5L, 900L) * 1000L)
                }
                e.code == 404 || (e.code == 400 && Regex("not found|not supported|not enabled|unsupported|does not exist|decommission").containsMatchIn(msg)) -> Health.hide(r.id, 24 * 3600_000L)
                else -> { Health.cool(r.id, 45_000L); noteLat(r.id, 8000) }
            }
        } else { Health.cool(r.id, 45_000L); noteLat(r.id, 12000) }
    }

    fun stream(history: List<ChatStore.Msg>, userParts: JSONArray, preferred: String, search: Boolean, complexity: Int,
               onDelta: (String) -> Unit, cancelled: () -> Boolean, setConn: (HttpURLConnection?) -> Unit): Result {
        val textOnly = (0 until userParts.length()).all { userParts.getJSONObject(it).has("text") }
        val readMs = if (codingTL.get() == true) 50000 else when (complexity) { 0 -> 6000; 1 -> 9000; else -> 30000 }
        val ranked = rankRoutes(preferred, complexity, textOnly, search).distinctBy { it.id }
        val avoid = avoidTL.get()
        // an independent second opinion: the model that wrote the code is not the one that reviews it (if any other model is available)
        val routes = if (avoid != null && ranked.any { (it.prov.name + " \u2022 " + it.model) != avoid }) ranked.filter { (it.prov.name + " \u2022 " + it.model) != avoid } else ranked
        if (routes.isEmpty()) throw Exception("No AI key has been added. Add one in Setup.")
        var last: Exception? = null; var tried = 0
        for (r in routes) {
            if (cancelled()) break
            if (Health.cooling(r.id)) continue
            if (tried >= (if (codingTL.get() == true) 40 else 18)) break
            tried++
            attemptNote = "Asking " + r.prov.name + " \u2022 " + r.model + " (try " + tried + ")"
            try {
                val res = if (r.prov.id == "gemini") geminiRoute(r, history, userParts, search, complexity, readMs, onDelta, cancelled, setConn)
                else openAiRoute(r, history, userParts, complexity, readMs, onDelta, cancelled, setConn)
                lastModel = r.prov.name + " \u2022 " + r.model
                attemptNote = ""
                return res
            } catch (e: Exception) {
                if (cancelled()) break
                last = e; failRoute(r, e)
                attemptNote = "That model failed (" + (e.message ?: "error").replace(Regex("\\s+"), " ").take(70) + ")" + (if (Health.hidden(r.id)) " and was removed from the list (paid or unavailable)" else "") + ". Trying the next one."
            }
        }
        if (cancelled()) return Result("", emptyList(), "")
        if (tried == 0) {
            val soon = routes.minOf { maxOf(Health.untilOf(it.id), Health.untilOf("key:" + it.keyId)) }
            val secs = ((soon - System.currentTimeMillis()) / 1000).coerceAtLeast(1)
            throw Exception("All keys and models are over quota. Available again in about ${if (secs > 120) "${secs / 60} minute" else "$secs second"}. Add another key in Setup to continue immediately.")
        }
        throw last ?: Exception("No AI model available")
    }

    private fun geminiRoute(r: Route, history: List<ChatStore.Msg>, userParts: JSONArray, search: Boolean, cx: Int, readMs: Int,
                            onDelta: (String) -> Unit, cancelled: () -> Boolean, setConn: (HttpURLConnection?) -> Unit): Result {
        val m = r.model
        val modes = if (cx >= 2) listOf(2) else thinkOrder(m)
        val sysRx = Regex("developer instruction|system instruction|system_instruction", RegexOption.IGNORE_CASE)
        val prev = KeyPool.pinned
        KeyPool.pinned = r.key
        try {
            var mi = 0
            while (mi < modes.size) {
                if (cancelled()) break
                val md = modes[mi]
                try {
                    val res = one(m, body(history, userParts, search, md, cx, !noSys(m)).toString().toByteArray(), readMs, onDelta, cancelled, setConn) { ms -> noteLat(r.id, ms) }
                    if (cx < 2) { thinkMode[m] = md; sp.edit().putInt("think_$m", md).apply() }
                    return res
                } catch (e: ApiError) {
                    val msg = e.message ?: ""
                    if (e.code == 400 && !noSys(m) && sysRx.containsMatchIn(msg)) { setNoSys(m); continue }
                    if (e.code == 400 && md < 2 && !msg.contains("API key", true) && !Regex("not found|not supported|not enabled|unsupported", RegexOption.IGNORE_CASE).containsMatchIn(msg)) { mi++; continue }
                    throw e
                }
            }
            throw Exception("The model did not respond")
        } finally { KeyPool.pinned = prev }
    }

    private fun cleanThink(s: String): String = s.replace(Regex("(?s)<think>.*?(</think>|$)"), "").trimStart()

    private fun openAiRoute(r: Route, history: List<ChatStore.Msg>, userParts: JSONArray, cx: Int, readMs: Int,
                            onDelta: (String) -> Unit, cancelled: () -> Boolean, setConn: (HttpURLConnection?) -> Unit): Result {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system()))
        for (m in history.takeLast(24)) {
            if (m.text.isBlank()) continue
            msgs.put(JSONObject().put("role", if (m.role == "user") "user" else "assistant").put("content", (if (m.role == "user") m.prompt else m.text).take(10000)))
        }
        val userText = (0 until userParts.length()).joinToString("\n\n") { userParts.getJSONObject(it).optString("text") }
        msgs.put(JSONObject().put("role", "user").put("content", userText))
        val body = JSONObject().put("model", r.model).put("messages", msgs).put("stream", true).put("temperature", 0.7)
            .put("max_tokens", if (big()) 12000 else when (cx) { 0 -> 512; 1 -> 2048; else -> 4096 })
        val t0 = System.currentTimeMillis()
        val c = URL(r.prov.base + "/chat/completions").openConnection() as HttpURLConnection
        setConn(c)
        val sb = StringBuilder()
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = readMs
            c.setRequestProperty("Authorization", "Bearer " + r.key); c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "text/event-stream"); c.setRequestProperty("X-Title", "Jarvis")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                val txt = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                var msg = try { JSONObject(txt).let { j -> j.optJSONObject("error")?.optString("message") ?: j.optString("message", txt.take(200)) } } catch (_: Exception) { txt.take(200) }
                c.getHeaderField("retry-after")?.toLongOrNull()?.let { msg += " [retry-after=$it]" }
                throw ApiError(code, msg)
            }
            var first = true
            val coding = codingTL.get() == true
            val cutoff = t0 + 300_000L
            try {
                c.inputStream.bufferedReader().use { rd ->
                    while (!cancelled()) {
                        val line = rd.readLine() ?: break
                        // a model that is too slow is dropped for the next one (code that is cut off half way is never accepted)
                        if (coding && System.currentTimeMillis() > cutoff) throw java.io.IOException("this model is too slow (over 5 minutes)")
                        if (!line.startsWith("data:")) continue
                        val d = line.substring(5).trim()
                        if (d == "[DONE]") break
                        val j = try { JSONObject(d) } catch (_: Exception) { continue }
                        val delta = j.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                        val piece = delta.optString("content", "")
                        if (piece.isNotEmpty() && piece != "null") {
                            sb.append(piece)
                            val shown = cleanThink(sb.toString())
                            if (shown.isNotEmpty()) {
                                if (first) { first = false; noteLat(r.id, System.currentTimeMillis() - t0) }
                                onDelta(shown)
                            }
                        }
                    }
                }
            } catch (e: java.io.IOException) { if ((sb.isEmpty() || coding) && !cancelled()) throw e }
        } finally { setConn(null); try { c.disconnect() } catch (_: Exception) { } }
        val out = cleanThink(sb.toString())
        if (out.isBlank() && !cancelled()) throw Exception("${r.prov.name} returned an empty response")
        return Result(out, emptyList(), r.label)
    }

    private fun one(model: String, payload: ByteArray, readMs: Int, onDelta: (String) -> Unit, cancelled: () -> Boolean, setConn: (HttpURLConnection?) -> Unit, onFirst: (Long) -> Unit): Result {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse")
        val t0 = System.currentTimeMillis()
        val c = KeyPool.openStream(model, url, payload, readMs)
        setConn(c)
        val sb = StringBuilder()
        val srcs = LinkedHashMap<String, String>()
        var block: String? = null
        var first = true
        val coding = codingTL.get() == true
        try {
            c.inputStream.bufferedReader().use { rd ->
                while (!cancelled()) {
                    val line = rd.readLine() ?: break
                    if (coding && System.currentTimeMillis() > t0 + 300_000L) throw java.io.IOException("this model is too slow (over 5 minutes)")
                    if (!line.startsWith("data:")) continue
                    val j = try { JSONObject(line.substring(5).trim()) } catch (_: Exception) { continue }
                    block = j.optJSONObject("promptFeedback")?.optString("blockReason")?.ifEmpty { null } ?: block
                    val cand = j.optJSONArray("candidates")?.optJSONObject(0) ?: continue
                    val ps = cand.optJSONObject("content")?.optJSONArray("parts")
                    if (ps != null) {
                        var added = false
                        for (i in 0 until ps.length()) {
                            val p = ps.getJSONObject(i)
                            if (p.has("text") && !p.optBoolean("thought")) { sb.append(p.optString("text")); added = true }
                        }
                        if (added) {
                            if (first) { first = false; onFirst(System.currentTimeMillis() - t0) }
                            onDelta(sb.toString())
                        }
                    }
                    val chunks = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
                    if (chunks != null) for (i in 0 until chunks.length()) {
                        val w = chunks.getJSONObject(i).optJSONObject("web") ?: continue
                        val u = w.optString("uri"); if (u.isNotBlank()) srcs[u] = w.optString("title").ifBlank { u }
                    }
                }
            }
        } catch (e: java.io.IOException) { if ((sb.isEmpty() || coding) && !cancelled()) throw e }
        finally { setConn(null); try { c.disconnect() } catch (_: Exception) { } }
        if (sb.isEmpty() && !cancelled()) throw Exception(if (block != null) "The AI did not answer this request ($block)." else "The AI returned an empty response.")
        return Result(sb.toString(), srcs.entries.map { it.value to it.key }, model)
    }

    // ---------- image generation / editing ----------
    /** Thrown when a photo edit needs a free third-party service and the user has to agree first. */
    private fun firstInlineImage(parts: JSONArray): ByteArray? {
        for (i in 0 until parts.length()) {
            val inl = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
            if (inl.optString("mimeType").startsWith("image/")) return Base64.decode(inl.getString("data"), Base64.DEFAULT)
        }
        return null
    }

    fun image(prompt: String, inputParts: JSONArray?, cancelled: () -> Boolean, setConn: (HttpURLConnection?) -> Unit,
              status: (String) -> Unit = {}, askConsent: () -> Boolean = { false }): ImageResult {
        var last: Exception? = null
        for (m in Models.imageModels().take(4)) {
            if (cancelled()) break
            try { return KeyPool.run(m) { key -> imageOnce(key, m, prompt, inputParts, setConn) } }
            catch (e: ApiError) {
                last = e
                val next = e.code == 404 || e.code == 429 || e.code == 403 || e.code == 408 || e.code in 500..599 ||
                    (e.code == 400 && (e.message?.contains("not found", true) == true || e.message?.contains("not supported", true) == true || e.message?.contains("modalit", true) == true))
                if (!next) throw e
            }
            catch (e: java.io.IOException) { if (cancelled()) break; last = e }
        }
        if (cancelled()) throw Exception("Cancelled.")
        if (inputParts != null) {
            val src = firstInlineImage(inputParts) ?: throw Exception("No photo was found to edit. Attach a photo and describe the change.")
            if (!askConsent()) throw Exception("The edit could not be completed: sending the photo to the free service was declined. With a paid Gemini key, photo editing runs directly on Google.")
            return try { horde(prompt, src, status, cancelled) }
            catch (e: Exception) { if (cancelled()) throw Exception("Cancelled."); throw Exception("Free photo editing failed: ${e.message}") }
        }
        status("Generating with a free service...")
        return try { pollinations(prompt, cancelled, setConn) }
        catch (e: Exception) {
            if (cancelled()) throw Exception("Cancelled.")
            status("Trying another free service (there may be a queue)...")
            try { horde(prompt, null, status, cancelled) }
            catch (e2: Exception) {
                if (cancelled()) throw Exception("Cancelled.")
                throw Exception("This key has no Gemini image quota (free keys have an image limit of 0). The free services also failed: ${e.message}; ${e2.message}")
            }
        }
    }

    /** Short helper call on the fastest model (used to turn a Hindi/Hinglish idea into a good English image prompt). */
    fun quickText(prompt: String, maxTokens: Int): String? {
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", maxTokens))
        for (m in Models.order(Kind.SIMPLE).take(2)) {
            try {
                return KeyPool.run(m) { key ->
                    val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent").openConnection() as HttpURLConnection
                    try {
                        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 6000; c.readTimeout = 12000
                        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
                        c.outputStream.use { it.write(body.toString().toByteArray()) }
                        val code = c.responseCode
                        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                        if (code !in 200..299) throw ApiError(code, txt.take(120))
                        JSONObject(txt).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text") ?: ""
                    } finally { try { c.disconnect() } catch (_: Exception) { } }
                }
            } catch (_: Exception) { }
        }
        return null
    }

    private fun englishPrompt(prompt: String, edit: Boolean): String {
        val ask = if (edit) "User ne apni photo ke liye ye badlav likha hai: \"$prompt\". Isse ek chhota English image prompt banao jo badlav ke BAAD wali photo ko describe kare (person, kapde/cheez, background, style, realistic). Max 40 words. Sirf prompt likho."
        else "Neeche kisi bhi bhasha mein image ka description hai. Isse ek detailed English image-generation prompt banao (subject, style, lighting, colors, composition; max 70 words). Sirf prompt likho, aur kuch nahi.\n\n$prompt"
        return quickText(ask, 200)?.trim()?.trim('"')?.takeIf { it.length in 8..900 } ?: prompt
    }

    /** Free fallback when Gemini image quota is 0: Pollinations (no key, about one image per 45 s per phone, up to 768x768). */
    private fun pollinations(prompt: String, cancelled: () -> Boolean, setConn: (HttpURLConnection?) -> Unit): ImageResult {
        val en = englishPrompt(prompt, false) + ", sharp focus, highly detailed, high resolution"
        val q = java.net.URLEncoder.encode(en.take(900), "UTF-8").replace("+", "%20")
        var last: Exception? = null
        for (model in listOf("flux", "zimage", "")) {
            if (cancelled()) throw Exception("Cancelled.")
            val mp = if (model.isEmpty()) "" else "&model=$model"
            val url = URL("https://image.pollinations.ai/prompt/$q?width=1024&height=1024&nologo=true$mp&seed=${(Math.random() * 1_000_000).toInt()}")
            val c = url.openConnection() as HttpURLConnection
            setConn(c)
            try {
                c.connectTimeout = 15000; c.readTimeout = 120000; c.setRequestProperty("User-Agent", "Jarvis-Android")
                val code = c.responseCode
                val ct = c.contentType ?: ""
                if (code in 200..299 && ct.startsWith("image/")) {
                    val bytes = c.inputStream.use { it.readBytes() }
                    if (bytes.size > 2000) return ImageResult(ImageFix.enhance(bytes), "image/jpeg",
                        "Because there is no Gemini image quota, this image was generated by a free service (Pollinations) and lightly enhanced.", "pollinations")
                    last = Exception("khali image mili")
                } else if (code == 429) { last = Exception("the free service returns one image per 45 seconds; please try again shortly"); break }
                else last = Exception("service error $code")
            } finally { setConn(null); try { c.disconnect() } catch (_: Exception) { } }
        }
        throw last ?: Exception("no image was returned")
    }

    /** AI Horde (volunteer GPUs, anonymous key). Slow queue, small images (about 512 px); also the only keyless way to edit a photo. */
    private fun horde(prompt: String, source: ByteArray?, status: (String) -> Unit, cancelled: () -> Boolean): ImageResult {
        val en = englishPrompt(prompt, source != null)
        var w = 512; var h = 512
        val body = JSONObject()
        if (source != null) {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(source, 0, source.size, o)
            val sz = ImageFix.hordeSize(maxOf(o.outWidth, 1), maxOf(o.outHeight, 1)); w = sz.first; h = sz.second
            body.put("source_image", ImageFix.webpBase64(source, w, h)).put("source_processing", "img2img")
        }
        val params = JSONObject().put("sampler_name", "k_euler_a").put("cfg_scale", 7).put("width", w).put("height", h).put("steps", 25).put("n", 1)
        if (source != null) params.put("denoising_strength", 0.55)
        body.put("prompt", "$en ### blurry, low quality, deformed, extra limbs, watermark, text").put("params", params)
            .put("nsfw", false).put("censor_nsfw", true).put("trusted_workers", false).put("slow_workers", true).put("r2", true).put("shared", true).put("models", JSONArray())
        fun call(method: String, path: String, payload: String?): Pair<Int, String> {
            val c = URL("https://aihorde.net/api/v2$path").openConnection() as HttpURLConnection
            try {
                c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = 60000
                c.setRequestProperty("apikey", "0000000000"); c.setRequestProperty("Client-Agent", "Jarvis:1.0:github.com/bjmass2121/Jarvis")
                if (payload != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(payload.toByteArray()) } }
                val code = c.responseCode
                return code to ((if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "")
            } finally { try { c.disconnect() } catch (_: Exception) { } }
        }
        val (code, txt) = call("POST", "/generate/async", body.toString())
        if (code !in 200..299) throw Exception(try { JSONObject(txt).optString("message", txt.take(150)) } catch (_: Exception) { txt.take(150) })
        val id = JSONObject(txt).getString("id")
        val t0 = System.currentTimeMillis()
        while (true) {
            if (cancelled()) { try { call("DELETE", "/generate/status/$id", null) } catch (_: Exception) { }; throw Exception("Cancelled.") }
            if (System.currentTimeMillis() - t0 > 6 * 60_000L) { try { call("DELETE", "/generate/status/$id", null) } catch (_: Exception) { }; throw Exception("The queue did not finish within 6 minutes. Please try again later") }
            Thread.sleep(3000)
            val (cc, ct) = call("GET", "/generate/check/$id", null)
            if (cc !in 200..299) continue
            val j = JSONObject(ct)
            if (j.optBoolean("faulted")) throw Exception("generation failed on the service")
            if (j.optBoolean("done")) break
            val qp = j.optInt("queue_position", -1); val wt = j.optInt("wait_time", -1)
            status(if (j.optInt("processing") > 0) "Generating on a GPU..." else "Queue mein: ${if (qp >= 0) "number $qp" else "intezaar"}${if (wt > 0) ", ~${wt}s" else ""}")
        }
        val (sc, st) = call("GET", "/generate/status/$id", null)
        if (sc !in 200..299) throw Exception("no result ($sc)")
        val gen = JSONObject(st).optJSONArray("generations")?.optJSONObject(0) ?: throw Exception("result khali")
        if (gen.optBoolean("censored")) throw Exception("blocked by the service's safety filter")
        val img = gen.optString("img")
        val bytes: ByteArray = if (img.startsWith("http")) {
            val c = URL(img).openConnection() as HttpURLConnection
            try { c.connectTimeout = 15000; c.readTimeout = 60000; c.inputStream.use { it.readBytes() } } finally { try { c.disconnect() } catch (_: Exception) { } }
        } else Base64.decode(img, Base64.DEFAULT)
        if (bytes.size < 1000) throw Exception("khali image mili")
        return ImageResult(ImageFix.enhance(bytes), "image/jpeg",
            if (source != null) "Edited by the free AI Horde service: suitable for small changes; faces and fine details may change." else "Generated by the free AI Horde service at a smaller size and lightly enhanced.", "ai-horde")
    }

    private fun imageOnce(key: String, model: String, prompt: String, inputParts: JSONArray?, setConn: (HttpURLConnection?) -> Unit): ImageResult {
        val parts = JSONArray()
        inputParts?.let { for (i in 0 until it.length()) parts.put(it.get(i)) }
        parts.put(JSONObject().put("text", prompt))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray(listOf("TEXT", "IMAGE"))))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        setConn(c)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 10000; c.readTimeout = 100000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(200) }
                throw ApiError(code, msg)
            }
            val j = JSONObject(txt)
            val ps = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            var bytes: ByteArray? = null; var mime = "image/png"; val sb = StringBuilder()
            if (ps != null) for (i in 0 until ps.length()) {
                val p = ps.getJSONObject(i)
                val inl = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                if (inl != null && bytes == null) { bytes = Base64.decode(inl.getString("data"), Base64.DEFAULT); mime = inl.optString("mimeType", inl.optString("mime_type", "image/png")) }
                else if (p.has("text") && !p.optBoolean("thought")) sb.append(p.optString("text"))
            }
            if (bytes != null) return ImageResult(bytes, mime, sb.toString().trim(), model)
            if (sb.isNotBlank()) throw RuntimeException("The AI did not generate an image: " + sb.toString().trim().take(220))
            throw java.io.IOException("The model did not return an image")
        } finally { setConn(null); try { c.disconnect() } catch (_: Exception) { } }
    }
}
