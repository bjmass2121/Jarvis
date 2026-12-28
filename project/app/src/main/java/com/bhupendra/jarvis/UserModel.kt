package com.bhupendra.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * One shared memory for Jarvis (voice) and the AI Chat panel. It learns, on the phone, which language the user speaks, how long
 * and in what style answers should be, topics and apps the user cares about, and (through a small background AI call) long-term facts.
 * Everything lives in app-private storage; the user can view, edit or wipe it from the AI Chat + menu.
 */
object UserModel {
    private val sp get() = JarvisApp.app.getSharedPreferences("usermodel", 0)
    private var cache: JSONObject? = null
    @Volatile private var turnHint = ""
    @Volatile private var learning = false
    @Volatile private var lastLearn = 0L

    var enabled: Boolean
        get() = sp.getBoolean("on", true)
        set(v) = sp.edit().putBoolean("on", v).apply()

    private val HING = setOf("hai", "hain", "kya", "kaise", "kar", "karo", "kro", "mujhe", "mera", "meri", "mere", "aap", "tum", "nahi", "nhi", "bhi", "ko", "se", "mein", "me", "ka", "ki", "ke",
        "ho", "hoon", "tha", "thi", "batao", "bata", "do", "de", "dena", "chahiye", "chahie", "aur", "par", "pe", "isko", "usko", "kyun", "kyu", "accha", "theek", "bhai", "yaar", "samjhao", "likho", "banao", "dikhao", "hota", "hoga", "wala", "wali")
    private val PERSIST = Regex("hamesha|always|aage se|aage ke liye|from now|ab se|every time|har baar|हमेशा|आगे से|अब से")
    private val SHORT = Regex("\\b(short|shorter|brief|chhota|chota|chhoti|sankshep|ek line|1 line|in short|sirf answer|tldr|tl;dr)\\b|संक्षेप|छोटा|छोटे में")
    private val LONG = Regex("\\b(detail|detailed|in detail|vistar|lamba|lambi|elaborate|deep|poora samjhao|step by step)\\b|विस्तार|लंबा|पूरा समझा")
    private val HI_X = Regex("hindi (me|mein)|in hindi|हिंदी में|हिन्दी में")
    private val EN_X = Regex("english (me|mein)|in english|इंग्लिश में|अंग्रेज़ी में|अंग्रेजी में")
    private val HING_X = Regex("hinglish")
    private val SENSITIVE = Regex("otp|password|passcode|\\bpin\\b|cvv|card number|aadhaar|aadhar|\\bpan\\b|\\b\\d{6,}\\b|पासवर्ड")
    private val TRIGGER = Regex("\\b(mera|meri|mere|main|mujhe|my|i am|i'm|i like|i love|i hate|i prefer|prefer|pasand|napasand|hamesha|always|never|aage se|from now|remember|yaad|short|detail|hindi|english|hinglish|call me|naam|rehta|rehti|padhta|padhti|student|class|exam|job|kaam karta|kaam karti)\\b|मुझे|मेरा|मेरी|मेरे|हमेशा|पसंद|याद")
    private val FORMATS = mapOf(
        "tables mein" to Regex("\\btable\\b|टेबल"), "bullet points mein" to Regex("\\b(bullet|points|point wise|pointwise)\\b"),
        "step-by-step" to Regex("\\b(steps|step by step|step-by-step)\\b"), "examples ke saath" to Regex("\\b(example|examples|udaharan)\\b|उदाहरण"),
        "sirf code" to Regex("code only|sirf code"), "pehle summary" to Regex("\\b(summary|saar|tldr)\\b|सारांश"))
    private val TOPICS = mapOf(
        "padhai" to Regex("padhai|exam|syllabus|chapter|\\bclass\\b|neet|\\bjee\\b|upsc|\\bssc\\b|board|homework|notes|ncert|school|college|परीक्षा|पढ़ाई"),
        "science" to Regex("physics|chemistry|biology|science|photosynthesis|atom|\\bcell\\b|विज्ञान"),
        "maths" to Regex("\\bmaths?\\b|algebra|geometry|calculus|equation|ganit|integral|गणित"),
        "coding" to Regex("\\bcode\\b|coding|program|python|java|kotlin|android|\\bbug\\b|\\bapi\\b|github|\\bsql\\b|html|css|javascript"),
        "news" to Regex("\\bnews\\b|khabar|samachar|समाचार|खबर"), "sports" to Regex("cricket|\\bipl\\b|football|\\bscore\\b|खेल"),
        "movies aur music" to Regex("movie|film|\\bsong\\b|gaana|music|web series|actor|गाना"), "health" to Regex("health|doctor|dawai|medicine|fitness|diet|exercise|sehat|स्वास्थ्य"),
        "paisa aur market" to Regex("\\bstock|\\bshare\\b|market|invest|mutual fund|\\bsip\\b|bitcoin|crypto|nifty|sensex|paisa|loan"),
        "tech" to Regex("\\bphone\\b|mobile|laptop|gadget|chatgpt|gemini|review"), "design aur images" to Regex("\\bimage\\b|\\blogo\\b|poster|wallpaper|design"),
        "safar" to Regex("\\btrip\\b|travel|ticket|\\btrain\\b|flight|hotel|ghumna"), "kaam aur career" to Regex("business|startup|marketing|resume|\\bjob\\b|interview"))

    @Synchronized private fun data(): JSONObject {
        cache?.let { return it }
        val o = try { JSONObject(sp.getString("p", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        cache = o; return o
    }
    @Synchronized private fun save() { cache?.let { sp.edit().putString("p", it.toString()).apply() } }
    private fun obj(k: String): JSONObject { val d = data(); return d.optJSONObject(k) ?: JSONObject().also { d.put(k, it) } }
    private fun arr(k: String): JSONArray { val d = data(); return d.optJSONArray(k) ?: JSONArray().also { d.put(k, it) } }
    private fun bump(o: JSONObject, k: String, by: Double = 1.0) { o.put(k, o.optDouble(k, 0.0) + by) }
    private fun top(o: JSONObject, n: Int, min: Double): List<String> =
        o.keys().asSequence().filter { o.optDouble(it, 0.0) >= min }.sortedByDescending { o.optDouble(it, 0.0) }.take(n).toList()

    private fun langOf(text: String): String {
        val letters = text.count { it.isLetter() }
        if (letters < 3) return ""
        val deva = text.count { it in '\u0900'..'\u097F' }
        if (deva * 2 > letters) return "deva"
        val words = text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        val h = words.count { it in HING }
        return if (h >= 2 || (words.size <= 3 && h >= 1)) "hing" else "en"
    }

    // ---------- instant local learning ----------
    fun observeUser(text: String, source: String) {
        turnHint = ""
        if (!enabled || text.isBlank()) return
        val t = text.lowercase()
        synchronized(this) {
            val d = data()
            val ex = obj("explicit")
            d.put("n", d.optInt("n") + 1)
            d.put("w", d.optInt("w") + text.trim().split(Regex("\\s+")).size)
            val l = langOf(text)
            if (l.isNotEmpty()) { val a = arr("langs"); a.put(l); while (a.length() > 30) a.remove(0) }
            val persist = PERSIST.containsMatchIn(t)
            val hint = StringBuilder()
            val lang = when { HING_X.containsMatchIn(t) -> "Hinglish (Roman Hindi)"; HI_X.containsMatchIn(t) -> "Hindi (Devanagari)"; EN_X.containsMatchIn(t) -> "English"; else -> "" }
            if (lang.isNotEmpty()) { hint.append("Is jawab ko $lang mein do. "); if (persist) ex.put("lang", lang) }
            val short = SHORT.containsMatchIn(t); val long = LONG.containsMatchIn(t)
            val lv = obj("len")
            if (short != long) {
                lv.put("short", lv.optDouble("short", 0.0) * 0.85 + (if (short) 1 else 0)); lv.put("long", lv.optDouble("long", 0.0) * 0.85 + (if (long) 1 else 0))
                if (short) { hint.append("Is jawab ko chhota aur seedha rakho. "); if (persist) ex.put("length", "chhota aur seedha") }
                else { hint.append("Is jawab ko detail mein, saaf step-by-step do. "); if (persist) ex.put("length", "detail mein") }
            }
            val fm = obj("fmt")
            for ((name, rx) in FORMATS) if (rx.containsMatchIn(t)) { bump(fm, name, if (persist) 3.0 else 1.0); hint.append("Is jawab mein $name do. ") }
            val tp = obj("topics")
            for ((name, rx) in TOPICS) if (rx.containsMatchIn(t)) bump(tp, name)
            if (!SENSITIVE.containsMatchIn(t)) {
                val rc = arr("recent")
                rc.put(JSONObject().put("s", source).put("t", text.trim().take(100)).put("time", System.currentTimeMillis()))
                while (rc.length() > 12) rc.remove(0)
            }
            turnHint = hint.toString()
        }
        save()
    }

    fun noteTool(name: String, target: String) {
        if (!enabled) return
        synchronized(this) {
            val o = obj("tools")
            if (name == "open_app" && target.isNotBlank()) bump(o, "app:" + target.lowercase().take(30))
            else if (name != "remember" && name != "forget" && name != "wait" && name != "read_screen") bump(o, "tool:$name")
        }
        save()
    }

    // ---------- what goes into the AI prompt ----------
    fun promptBlock(forChat: Boolean): String {
        val facts = if (forChat) Prefs.memories else emptyList()
        val factsText = if (facts.isEmpty()) "" else "\n- User ne ya Jarvis ne ye yaad rakha hai: " + facts.joinToString("; ")
        if (!enabled) return if (factsText.isEmpty()) "" else "\nUSER PROFILE:$factsText"
        return synchronized(this) {
            val d = data(); val ex = obj("explicit"); val ai = obj("ai")
            val lines = ArrayList<String>()
            val n = d.optInt("n")
            val langs = arr("langs")
            val explicitLang = ex.optString("lang")
            if (explicitLang.isNotEmpty()) lines.add("Bhasha: $explicitLang (user ne khud kaha) - jab tak user alag bhasha mein na likhe, isi mein jawab do.")
            else if (langs.length() >= 3) {
                val c = HashMap<String, Int>(); for (i in 0 until langs.length()) c[langs.getString(i)] = (c[langs.getString(i)] ?: 0) + 1
                val best = c.maxByOrNull { it.value }?.key
                val nm = when (best) { "deva" -> "Hindi (Devanagari)"; "hing" -> "Hinglish (Roman Hindi)"; else -> "English" }
                lines.add("Bhasha: aam taur par $nm mein baat karta hai.")
            }
            val lv = obj("len")
            val explicitLen = ex.optString("length")
            if (explicitLen.isNotEmpty()) lines.add("Jawab ki length: $explicitLen (user ne khud kaha).")
            else if (lv.optDouble("short", 0.0) >= 3 && lv.optDouble("short", 0.0) > 2 * lv.optDouble("long", 0.0)) lines.add("Jawab ki length: aam taur par chhota aur seedha pasand karta hai.")
            else if (lv.optDouble("long", 0.0) >= 3 && lv.optDouble("long", 0.0) > 2 * lv.optDouble("short", 0.0)) lines.add("Jawab ki length: aam taur par detail wale jawab pasand karta hai.")
            else if (n >= 12 && d.optInt("w") / n <= 5) lines.add("User ke message bahut chhote hote hain; jawab bhi chhote aur kaam ke rakho.")
            val fm = top(obj("fmt"), 3, 2.0)
            if (fm.isNotEmpty()) lines.add("Pasand ka format: " + fm.joinToString(", ") + ".")
            val tp = top(obj("topics"), 4, 2.0)
            if (tp.isNotEmpty()) lines.add("Dilchaspi / aksar poochhe jaane wale vishay: " + tp.joinToString(", ") + ".")
            val apps = top(obj("tools"), 5, 3.0).filter { it.startsWith("app:") }.map { it.removePrefix("app:") }
            if (apps.isNotEmpty()) lines.add("Aksar kholne wale apps: " + apps.joinToString(", ") + ".")
            val keys = ai.keys().asSequence().toList()
            for (k in keys) { val v = ai.optString(k); if (v.isNotBlank()) lines.add("${k.replaceFirstChar { it.uppercase() }}: $v") }
            val now = System.currentTimeMillis()
            val rc = arr("recent")
            val recent = (0 until rc.length()).map { rc.getJSONObject(it) }.filter { now - it.optLong("time") < 48 * 3600_000L }.takeLast(5)
                .joinToString(" | ") { (if (it.optString("s") == "voice") "Jarvis se" else "AI Chat mein") + ": " + it.optString("t") }
            if (recent.isNotEmpty()) lines.add("Haal ki baatein (chat aur voice dono): $recent")
            val prj = try { RunnerStore.list().take(8).joinToString(" | ") { RunnerStore.brief(it) } } catch (_: Exception) { "" }
            if (prj.isNotEmpty()) lines.add("Jarvis Code Runner ke projects (naam, kaisa, kab banaya): $prj. User inme badlav/upgrade maange to wahi project update karo.")
            if (lines.isEmpty() && factsText.isEmpty() && turnHint.isEmpty()) return@synchronized ""
            val sb = StringBuilder("\nUSER PROFILE (Jarvis ne khud seekha; AI Chat aur Jarvis voice ke liye ek hi hai):\n")
            lines.forEach { sb.append("- ").append(it).append('\n') }
            if (factsText.isNotEmpty()) sb.append(factsText.removePrefix("\n")).append('\n')
            if (turnHint.isNotEmpty()) sb.append("- ABHI KE MESSAGE KE LIYE (sabse zaroori): ").append(turnHint).append('\n')
            sb.append("Is profile ko natural tareeke se use karo, par user ko tab tak mat batao jab tak wo na puchhe. Agar user ne abhi alag bhasha ya length maangi hai to wahi follow karo.")
            sb.toString()
        }
    }

    fun summary(): String {
        val d = data(); val ex = obj("explicit"); val ai = obj("ai")
        val sb = StringBuilder()
        if (!enabled) sb.append("(Seekhna abhi band hai)\n\n")
        val langs = arr("langs")
        if (ex.optString("lang").isNotEmpty()) sb.append("Bhasha: ").append(ex.optString("lang")).append('\n')
        else if (langs.length() >= 3) {
            val c = HashMap<String, Int>(); for (i in 0 until langs.length()) c[langs.getString(i)] = (c[langs.getString(i)] ?: 0) + 1
            sb.append("Bhasha: ").append(when (c.maxByOrNull { it.value }?.key) { "deva" -> "Hindi"; "hing" -> "Hinglish"; else -> "English" }).append('\n')
        }
        if (ex.optString("length").isNotEmpty()) sb.append("Length: ").append(ex.optString("length")).append('\n')
        else { val lv = obj("len"); if (lv.optDouble("short", 0.0) >= 3) sb.append("Length: aam taur par chhota\n") else if (lv.optDouble("long", 0.0) >= 3) sb.append("Length: aam taur par detail\n") }
        val fm = top(obj("fmt"), 3, 2.0); if (fm.isNotEmpty()) sb.append("Format: ").append(fm.joinToString(", ")).append('\n')
        val tp = top(obj("topics"), 5, 2.0); if (tp.isNotEmpty()) sb.append("Dilchaspi: ").append(tp.joinToString(", ")).append('\n')
        val apps = top(obj("tools"), 5, 3.0).filter { it.startsWith("app:") }.map { it.removePrefix("app:") }
        if (apps.isNotEmpty()) sb.append("Aksar apps: ").append(apps.joinToString(", ")).append('\n')
        for (k in ai.keys().asSequence().toList()) if (ai.optString(k).isNotBlank()) sb.append(k.replaceFirstChar { it.uppercase() }).append(": ").append(ai.optString(k)).append('\n')
        val prj2 = try { RunnerStore.list().take(8) } catch (_: Exception) { emptyList() }
        if (prj2.isNotEmpty()) { sb.append("Projects:\n"); prj2.forEach { sb.append("- ").append(RunnerStore.brief(it)).append('\n') } }
        val facts = Prefs.memories
        if (facts.isNotEmpty()) { sb.append("\nYaad rakhi baatein:\n"); facts.forEach { sb.append("- ").append(it).append('\n') } }
        sb.append("\nMessages dekhe: ").append(d.optInt("n"))
        if (sb.length < 40) return "Abhi tak kuch khaas nahi seekha. Jaise jaise aap baat karenge, Jarvis aapki bhasha, length aur pasand yaad karta jayega."
        return sb.toString().trim()
    }

    fun resetAll() {
        synchronized(this) { cache = JSONObject(); sp.edit().clear().apply() }
        Prefs.memories = emptyList()
    }

    /** 'yaad rakho ...', 'bhool jao ...', 'mere baare mein kya jaante ho' work inside AI Chat too. */
    fun memoryCommand(text: String): String? {
        val t = text.trim()
        val ic = RegexOption.IGNORE_CASE
        Regex("^(?:please |plz )?(?:yaad rakho|yad rakho|याद रखो|remember(?: that)?)[ ,:\\-]+(.{4,200})$", ic).find(t)?.let {
            val f = it.groupValues[1].trim().trimEnd('.')
            if (SENSITIVE.containsMatchIn(f.lowercase())) return "Password, OTP ya card jaisi baatein main yaad nahi rakhta."
            Prefs.remember(f); return "Saved: $f. Both AI Chat and Jarvis will remember this."
        }
        Regex("^(?:bhool jao|bhul jao|भूल जाओ|forget(?: that)?)[ ,:\\-]+(.{3,200})$", ic).find(t)?.let {
            val n = Prefs.forget(it.groupValues[1].trim())
            return if (n > 0) "$n baat bhula di." else "No saved memory matches that."
        }
        if (Regex("^(?:mere baare mein kya jaante ho|tum mujhe kitna jaante ho|what do you know about me|jarvis ne kya seekha)\\??$", ic).matches(t)) return summary()
        return null
    }

    // ---------- background learning with a small AI call ----------
    fun learnAsync(user: String, reply: String) {
        if (!enabled || Prefs.apiKey.isBlank() || user.isBlank()) return
        val n = synchronized(this) { data().optInt("n") }
        val l = user.lowercase()
        if (SENSITIVE.containsMatchIn(l)) return
        if (!(TRIGGER.containsMatchIn(l) || (n > 0 && n % 6 == 0))) return
        val now = System.currentTimeMillis()
        if (learning || now - lastLearn < 15000) return
        learning = true; lastLearn = now
        Thread { try { learn(user, reply) } catch (_: Exception) { } finally { learning = false } }.start()
    }

    private fun sim(a: String, b: String): Boolean {
        val x = a.lowercase().replace(Regex("\\W+"), " ").trim(); val y = b.lowercase().replace(Regex("\\W+"), " ").trim()
        return x == y || x.contains(y) || y.contains(x)
    }

    private fun learn(user: String, reply: String) {
        val known = Prefs.memories.takeLast(30).joinToString("\n") { "- $it" }
        val prompt = "Tum ek user-profile learner ho. Neeche user ka naya message hai (aur AI ka chhota jawab). Sirf wahi jaankari nikalo jo user ke baare mein LAMBE SAMAY tak kaam aaye: " +
            "naam/rishte, pasand-napasand, padhai/kaam, goals, kaunsi bhasha ya kaisi length/style ka jawab pasand hai, baar-baar aane wali zaroorat. " +
            "Ek-baar ke sawal ka content mat likho. Password, OTP, card, bank, Aadhaar jaisi cheezein kabhi mat likho. Har fact chhota (max 15 shabd) aur Hinglish mein ho.\n" +
            "JSON hi do: {\"facts\":[\"...\"],\"prefs\":{\"language\":\"\",\"length\":\"\",\"style\":\"\",\"format\":\"\",\"level\":\"\"},\"forget\":[\"...\"]}. Kuch naya na ho to khali list aur khali strings do.\n" +
            "Pehle se yaad:\n${known.ifBlank { "(kuch nahi)" }}\n\nUser ka message: ${user.take(500)}\nAI ka jawab: ${reply.take(300)}"
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0.1).put("maxOutputTokens", 500).put("responseMimeType", "application/json"))
        var out: String? = null
        for (m in Models.order(Kind.SIMPLE).take(2)) {
            try {
                out = KeyPool.run(m) { key ->
                    val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent").openConnection() as HttpURLConnection
                    try {
                        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 15000
                        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
                        c.outputStream.use { it.write(body.toString().toByteArray()) }
                        val code = c.responseCode
                        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                        if (code !in 200..299) throw ApiError(code, txt.take(120))
                        JSONObject(txt).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text") ?: ""
                    } finally { try { c.disconnect() } catch (_: Exception) { } }
                }
                break
            } catch (_: Exception) { }
        }
        val raw = out?.trim()?.removePrefix("```json")?.removePrefix("```")?.removeSuffix("```")?.trim() ?: return
        val j = try { JSONObject(raw) } catch (_: Exception) { return }
        var added = 0
        j.optJSONArray("facts")?.let { fa ->
            for (i in 0 until fa.length()) {
                val s = fa.optString(i).trim().take(140)
                if (s.length < 6 || SENSITIVE.containsMatchIn(s.lowercase())) continue
                if (Prefs.memories.any { sim(it, s) }) continue
                Prefs.remember(s); added++
                if (added >= 3) break
            }
        }
        j.optJSONArray("forget")?.let { fa -> for (i in 0 until minOf(3, fa.length())) { val s = fa.optString(i).trim(); if (s.length >= 4) Prefs.forget(s) } }
        val pr = j.optJSONObject("prefs")
        if (pr != null) synchronized(this) {
            val ai = obj("ai")
            for (k in listOf("language", "length", "style", "format", "level")) {
                val v = pr.optString(k).trim()
                if (v.isNotEmpty() && v.length <= 80 && !v.equals("none", true) && !v.equals("null", true)) ai.put(k, v)
            }
        }
        save()
    }
}
