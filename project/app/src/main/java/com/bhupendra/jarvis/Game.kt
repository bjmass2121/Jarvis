package com.bhupendra.jarvis

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One step decision from the vision model: what game/screen this is and the touches to make next. */
object GameAi {
    class Act(val t: String, val x: Float, val y: Float, val x2: Float, val y2: Float, val ms: Long, val i: Int = -1, val text: String = "")
    class Decision(val isGame: Boolean, val game: String, val done: Boolean, val say: String, val stop: String, val confirm: String, val acts: List<Act>)

    private fun system(mode: String, goal: String): String =
        "You control an Android phone only through screenshots and touches. Reply with ONE JSON object and nothing else.\n" +
        (if (mode == "game") "Job: play the mobile game on screen like a skilled human player, continuously, until told to stop. First identify the game and how it is played. In menus tap Play/Start/Continue/Next/Retry. When a round ends, start another.\n"
         else "Job: do this task on the current screen like a careful human: $goal. When the task is finished set done=true.\n") +
        "Coordinates are percentages 0-100 of screen width (x) and height (y), origin top-left.\n" +
        "JSON schema: {\"is_game\":true|false,\"game\":\"name\",\"done\":false,\"say\":\"max 8 words about what you do\",\"stop\":\"\",\"confirm\":\"\"," +
        "\"actions\":[{\"t\":\"tap\",\"x\":50,\"y\":50},{\"t\":\"swipe\",\"x\":50,\"y\":70,\"x2\":50,\"y2\":30,\"ms\":250},{\"t\":\"hold\",\"x\":50,\"y\":50,\"ms\":800},{\"t\":\"wait\",\"ms\":300},{\"t\":\"back\"}]}\n" +
        "Rules: at most 4 actions per reply, ordered; use wait only when the screen needs time. For fast games predict ahead and chain actions.\n" +
        "Closing ads: only tap X, Close or Skip buttons. NEVER tap " + listOf("Buy", "Purchase", "Subscribe", "Install", "Download", "Update", "Rate", "Share", "Sign in", "Allow").filter { !goal.contains(it, true) }.joinToString(", ") + ", or anything that spends money or shares data, unless the user explicitly asked for it in the job. NEVER type passwords, OTP or personal details.\n" +
        "If a purchase, payment, login, permission, age-check, or irreversible action (send, post, delete, call) is needed, put a short reason in \"confirm\" and leave actions empty. If the screen is not what the job expects, or you are stuck, put a short reason in \"stop\".\n" +
        "Keep all strings short."

    private fun post(model: String, body: JSONObject): JSONObject = KeyPool.run(model) { key -> postWith(key, model, body) }

    private fun postWith(key: String, model: String, body: JSONObject): JSONObject {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 15000
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            val msg = try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(160) }
            throw ApiError(code, msg)
        }
        return JSONObject(txt)
    }

    fun jpeg(bmp: Bitmap, width: Int = 540): ByteArray {
        val h = (bmp.height * width / bmp.width.toFloat()).toInt().coerceAtLeast(1)
        val s = Bitmap.createScaledBitmap(bmp.copy(Bitmap.Config.ARGB_8888, false), width, h, true)
        val bo = java.io.ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 68, bo)
        return bo.toByteArray()
    }

    fun decide(img: ByteArray, mode: String, goal: String, hist: List<String>, step: Int, stuck: Int, appLabel: String): Decision {
        val text = "App: $appLabel. Step $step." + (if (stuck >= 3) " WARNING: the screen has not changed for $stuck steps, try something different or stop." else "") +
            (if (hist.isNotEmpty()) "\nYour last actions: " + hist.takeLast(6).joinToString(" | ") else "") + "\nWhat next?"
        fun body(think: Boolean): JSONObject {
            val parts = JSONArray()
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", android.util.Base64.encodeToString(img, android.util.Base64.NO_WRAP))))
                .put(JSONObject().put("text", text))
            val gc = JSONObject().put("temperature", 0.4).put("maxOutputTokens", 700).put("responseMimeType", "application/json")
            if (think) gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            return JSONObject().put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system(mode, goal)))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts))).put("generationConfig", gc)
        }
        var last: Exception? = null
        val deadline = System.currentTimeMillis() + 45_000L
        for (m in Models.order(Kind.ACTION).distinct().take(8)) {
            if (System.currentTimeMillis() > deadline) break
            for (think in listOf(true, false)) {
                try { return parse(post(m, body(think))) }
                catch (e: ApiError) {
                    last = e
                    if (e.code == 400 && think) continue
                    if (e.code in listOf(429, 500, 502, 503, 504)) try { Thread.sleep(400) } catch (_: Exception) { }
                    break
                }
                catch (e: java.io.IOException) { last = e; break }
            }
        }
        throw last ?: Exception("No vision model is available")
    }

    /** Text-only decision from the numbered list of what is on screen. Goes through the multi-provider fallback, so any available model can answer. */
    fun decideText(screen: String, goal: String, hist: List<String>, step: Int, stuck: Int): Decision {
        val sys = "You operate an Android phone through its accessibility tree. Reply with ONE JSON object only (no markdown, no explanation).\n" +
            "Job: $goal. Set done=true when the job is finished.\n" +
            "The screen is a numbered list: [n] label @x%,y% [tags]. Use the number n to act.\n" +
            "JSON: {\"done\":false,\"say\":\"max 8 words\",\"stop\":\"\",\"confirm\":\"\",\"actions\":[{\"t\":\"click\",\"i\":3},{\"t\":\"type\",\"text\":\"hello\"},{\"t\":\"scroll\",\"text\":\"down\"},{\"t\":\"enter\"},{\"t\":\"back\"},{\"t\":\"home\"},{\"t\":\"wait\",\"ms\":500}]}\n" +
            "Rules: at most 3 actions per reply. Prefer the item whose label matches the job. If the target is not visible, scroll. Never buy, pay, subscribe, enter passwords/OTP, or send/post/delete/call without the user asking for it: put a short reason in confirm and leave actions empty. If stuck or the screen does not fit the job, put a short reason in stop."
        val prompt = "Step $step." + (if (stuck >= 3) " WARNING: the screen has not changed for $stuck steps; try something different or stop." else "") +
            (if (hist.isNotEmpty()) "\nYour last actions: " + hist.takeLast(5).joinToString(" | ") else "") + "\n\nSCREEN:\n" + screen.take(9000)
        return parseText(AiChatEngine.quick(prompt, sys))
    }

    private fun parse(r: JSONObject): Decision {
        val ps = r.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: throw Exception("AI ne jawab nahi diya")
        val sb = StringBuilder()
        for (i in 0 until ps.length()) { val p = ps.getJSONObject(i); if (!p.optBoolean("thought")) sb.append(p.optString("text")) }
        return parseText(sb.toString())
    }

    fun parseText(s: String): Decision {
        val a = s.indexOf('{'); val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) throw Exception("The AI reply could not be understood")
        val o = JSONObject(s.substring(a, b + 1))
        val arr = o.optJSONArray("actions") ?: JSONArray()
        val acts = ArrayList<Act>()
        for (i in 0 until minOf(4, arr.length())) {
            val x = arr.optJSONObject(i) ?: continue
            acts.add(Act(x.optString("t").lowercase(), x.optDouble("x", 50.0).toFloat(), x.optDouble("y", 50.0).toFloat(),
                x.optDouble("x2", 50.0).toFloat(), x.optDouble("y2", 50.0).toFloat(), x.optLong("ms", 300L), x.optInt("i", -1), x.optString("text")))
        }
        return Decision(o.optBoolean("is_game", true), o.optString("game"), o.optBoolean("done", false), o.optString("say"), o.optString("stop"), o.optString("confirm"), acts)
    }
}

/**
 * Plays a game (or does a task) on the current screen like a person: screenshot -> decide -> touch -> repeat, until told to stop.
 * Each step needs the internet and an AI call, so it suits slow and turn-based games far better than fast action games.
 */
object GameAgent {
    @Volatile var running = false
    @Volatile private var stopFlag = false
    private val blockedWords = listOf("bank", "upi", "phonepe", "paytm", "paisa", "sbi", "yono", "wallet", "amazon pay", "razorpay", "digilocker", "authenticator", "password", "gpay", "bhim")

    private fun clean(raw: String) = raw.lowercase().replace(Regex("[\\p{Punct}\u0964]+"), " ").replace(Regex("\\s+"), " ").trim()

    fun isStop(raw: String): Boolean {
        val t = clean(raw)
        return Regex("(?<![\\p{L}\\p{M}])(stop|band|ruko|ruk|bas|roko|rok|khatam|बंद|रुको|रुक|बस|रोको)(?![\\p{L}\\p{M}])").containsMatchIn(t) && t.split(" ").size <= 6
    }

    fun stop() { stopFlag = true }

    fun isBlocked(pkg: String, label: String): Boolean = blockedWords.any { pkg.lowercase().contains(it) || label.lowercase().contains(it) }

    fun tryHandle(raw: String): String? {
        val t = clean(raw)
        if (running && isStop(raw)) { stop(); return "Understood. Stopping." }
        if (!running && ScreenTap.wantsRead(t)) return ScreenTap.readScreen()
        if (!running && ScreenTap.isTapCommand(t)) return ScreenTap.run(raw, t)
        val gameWord = Regex("(?<![\\p{L}\\p{M}])(game|gam|गेम|khel|khelo|khelna|khal|khalo|खेल|खेलो|खेलना|खल)(?![\\p{L}\\p{M}])").containsMatchIn(t)
        val playVerb = Regex("(?<![\\p{L}\\p{M}])(khel|khelo|khelna|khal|khalo|play|chala|chalao|chalu|start|shuru|खेल|खेलो|खेलना|खल|चला|चलाओ|शुरू)(?![\\p{L}\\p{M}])").containsMatchIn(t)
        val music = Regex("(?<![\\p{L}\\p{M}])(song|songs|music|gaana|gana|gane|gaane|गाना|गाने|म्यूजिक)(?![\\p{L}\\p{M}])").containsMatchIn(t)
        val task = Regex("^(?:is |iss |isi )?screen (?:par|pe|per|ke upar|mein|me) (.+?)(?: kar do| karo| kardo| kar de| kar)?$").find(t)?.groupValues?.get(1)?.trim().orEmpty()
        val mode = when {
            gameWord && playVerb && !music -> "game"
            task.length >= 3 -> "task"
            else -> return null
        }
        if (running) return "A screen task is already running. Say 'Jarvis' and then 'stop' to end it."
        val acc = JarvisAccessibility.instance ?: return "Turn on Jarvis Control (Accessibility) in Setup to control the screen."
        if (mode == "game" && Prefs.apiKey.isBlank()) return "Games are played through Gemini vision. Add a Gemini API key in Setup."
        if (mode == "game" && android.os.Build.VERSION.SDK_INT < 30) return "Seeing the screen needs Android 11 or later."
        val named = Device.appMentioned(t)
        if (named != null && acc.foregroundPkg() != named.pkg) { Device.openApp(named.label, false); Thread.sleep(3500) }
        val pkg = acc.foregroundPkg()
        val label = Device.installedApps().firstOrNull { it.pkg == pkg }?.label ?: pkg
        if (isBlocked(pkg, label)) return "Ye payment ya bank jaisa app lag raha hai ($label). Isme maine kuch nahi kiya."
        stopFlag = false; running = true
        val goal = if (mode == "task") task else ""
        Thread({ if (mode == "task") taskLoop(goal, pkg, label) else loop(mode, goal, pkg, label) }, "game-agent").start()
        return if (mode == "game") "Watching the game in $label and starting to play. Say 'Jarvis' and then 'stop' to end it."
        else "Working on the screen: $goal. Say 'Jarvis' and then 'stop' to end it."
    }

    /** "jo download button dikh raha hai use press kar de" -> "download" */
    private fun tapTarget(task: String): String {
        val drop = setOf("jo", "dikh", "dikha", "dikhai", "dikhaai", "dikhe", "diya", "raha", "rahi", "rahe", "hai", "hain", "button", "use", "usse", "isko", "isse", "iska", "uske", "uska", "uski", "ise", "type", "press", "tap", "click", "touch",
            "kar", "karo", "kardo", "de", "do", "dabao", "dabana", "daba", "dabaye", "pe", "par", "per", "ko", "ka", "ki", "ke", "wala", "wale", "wali", "screen", "ek", "aur", "bhi", "the", "a", "on", "this", "that", "please", "toh", "to", "ab", "abhi", "yahan", "yaha", "mein", "me", "se")
        return task.split(" ").map { it.trim() }.filter { it.isNotBlank() && it !in drop }.joinToString(" ")
    }

    /** Task mode: read the screen as text, ask any available AI model (full provider fallback), act, repeat. Vision is only the backup. */
    private fun taskLoop(goal: String, pkg0: String, label: String) {
        val started = System.currentTimeMillis()
        val hist = ArrayList<String>()
        var step = 0; var same = 0; var lastSig = 0
        try {
            while (!stopFlag) {
                if (System.currentTimeMillis() - started > 10 * 60_000L) { finish("Stopped after 10 minutes without completing the task."); return }
                val acc = JarvisAccessibility.instance ?: run { finish("Accessibility was turned off, so I stopped."); return }
                if (isBlocked(acc.foregroundPkg(), "")) { finish("A payment or banking app came to the front, so I stopped."); return }
                step++
                if (step > 40) { finish("The task was not completed within 40 steps, so I stopped."); return }
                Bus.state(JState.THINKING, "Reading the screen (step $step)")
                val screen = acc.readScreen()
                val sig = screen.hashCode(); same = if (sig == lastSig) same + 1 else 0; lastSig = sig
                var dec: GameAi.Decision? = null; var err = ""
                try { AppKnowledge.scheduleLearn(acc); dec = GameAi.decideText(screen, goal + AppKnowledge.recall(acc.foregroundPkg(), goal), hist, step, same) } catch (e: Exception) { err = e.message ?: "" }
                if (dec == null && android.os.Build.VERSION.SDK_INT >= 30) {
                    val bmp = acc.screenshotBitmap()
                    if (bmp != null) try { dec = GameAi.decide(GameAi.jpeg(bmp), "task", goal, hist, step, same, label) } catch (e: Exception) { err += " / " + (e.message ?: "") }
                }
                if (dec == null) { finish("No AI service could respond just now (${err.take(110)}). Please try again in a moment."); return }
                if (stopFlag) break
                if (dec.confirm.isNotBlank()) { finish("I need your permission before continuing: ${dec.confirm}."); return }
                if (dec.stop.isNotBlank()) { finish("Stopped: ${dec.stop}"); return }
                if (dec.done) {
                    if (acc.lastTap.delivered && !acc.lastTap.verified) finish("I tapped, but the screen did not respond, so I cannot confirm that it worked.")
                    else { try { AppKnowledge.saveHowTo(acc.foregroundPkg().ifBlank { pkg0 }, goal, hist.toList()) } catch (_: Exception) { }; finish("Completed: ${dec.say.ifBlank { goal }}") }
                    return
                }
                if (same >= 4) { finish("The screen is not changing, so I stopped."); return }
                val dm = acc.resources.displayMetrics
                for (a in dec.acts) {
                    if (stopFlag) break
                    when (a.t) {
                        "click" -> { if (a.i > 0) acc.clickIndex(a.i) else if (a.text.isNotBlank()) acc.clickTextSmart(a.text) }
                        "type" -> acc.typeText(a.text)
                        "scroll" -> acc.scroll(a.text.ifBlank { "down" })
                        "enter" -> acc.pressEnter()
                        "back" -> acc.key("back")
                        "home" -> acc.key("home")
                        "wait" -> Thread.sleep(a.ms.coerceIn(50, 1500))
                        "tap" -> acc.gameTap(a.x.coerceIn(1f, 99f) / 100f * dm.widthPixels, a.y.coerceIn(1f, 99f) / 100f * dm.heightPixels)
                        "swipe" -> acc.gameSwipe(a.x.coerceIn(1f, 99f) / 100f * dm.widthPixels, a.y.coerceIn(1f, 99f) / 100f * dm.heightPixels, a.x2.coerceIn(1f, 99f) / 100f * dm.widthPixels, a.y2.coerceIn(1f, 99f) / 100f * dm.heightPixels, a.ms.coerceIn(80, 1200))
                    }
                    Thread.sleep(80)
                }
                hist.add(dec.say.ifBlank { dec.acts.joinToString(",") { it.t } } + if (dec.acts.any { it.t == "click" } && !acc.lastTap.verified) " (no visible effect)" else "")
                Thread.sleep(400)
            }
            finish("Stopped.")
        } catch (e: Exception) {
            finish("Something went wrong, so I stopped: ${e.message?.take(80)}")
        } finally { running = false }
    }

    private fun finish(msg: String) {
        running = false
        Bus.say("Jarvis", msg)
        JarvisApp.main.post { Speaker.say(msg) }
    }

    private fun loop(mode: String, goal: String, pkg0: String, label: String) {
        val started = System.currentTimeMillis()
        val hist = ArrayList<String>()
        var step = 0; var stuck = 0; var lastSig = ""; var away = 0; var dark = 0; var noShot = 0
        var gameName = ""
        try {
            while (!stopFlag) {
                if (System.currentTimeMillis() - started > 60 * 60_000L) { finish("60 minute ho gaye, battery aur quota ke liye rok diya. $step step khele."); return }
                val acc = JarvisAccessibility.instance ?: run { finish("Accessibility band ho gayi, rok diya."); return }
                val pkg = acc.foregroundPkg()
                if (isBlocked(pkg, "")) { finish("Payment ya bank wala app aa gaya, maine rok diya."); return }
                if (pkg.isNotBlank() && pkg0.isNotBlank() && pkg != pkg0) { away++; if (away >= 4) { finish("App se bahar nikal gaya, rok diya."); return }; Thread.sleep(500); continue } else away = 0
                Bus.state(JState.THINKING, "Game: screen dekh raha hoon (step ${step + 1})")
                val bmp = acc.screenshotBitmap()
                if (bmp == null) { noShot++; if (noShot > 12) { finish("Screenshot nahi mil pa raha, rok diya."); return }; Thread.sleep(450); continue }
                noShot = 0
                val tiny = Bitmap.createScaledBitmap(bmp.copy(Bitmap.Config.ARGB_8888, false), 8, 8, true)
                val sig = StringBuilder(); var lum = 0L
                for (yy in 0 until 8) for (xx in 0 until 8) { val p = tiny.getPixel(xx, yy); val l = ((p shr 16 and 255) + (p shr 8 and 255) + (p and 255)) / 3; lum += l; sig.append(l / 24) }
                if (lum / 64 < 3) { dark++; if (dark >= 3) { finish("Is app ne screenshot block kiya hai (kaali screen), isliye main khel nahi sakta."); return } } else dark = 0
                stuck = if (sig.toString() == lastSig) stuck + 1 else 0
                lastSig = sig.toString()
                step++
                val dec = try { GameAi.decide(GameAi.jpeg(bmp), mode, goal, hist, step, stuck, label) } catch (e: Exception) {
                    finish("AI se jawab nahi mila (${e.message?.take(90)}). Quota ya internet check kijiye. $step step ho chuke."); return
                }
                if (stopFlag) break
                if (step == 1) {
                    if (mode == "game" && !dec.isGame) { finish("Ye screen game jaisi nahi lag rahi, isliye maine kuch nahi kiya."); return }
                    gameName = dec.game
                    if (gameName.isNotBlank()) Bus.say("Jarvis", "Game pehchana: $gameName")
                }
                if (dec.confirm.isNotBlank()) { finish("Aage badhne se pehle aapki ijazat chahiye: ${dec.confirm}. Maine ruk kar kuch nahi dabaya."); return }
                if (dec.stop.isNotBlank()) { finish("Rok diya: ${dec.stop}"); return }
                if (mode == "task" && dec.done) { finish("Kaam ho gaya: ${dec.say.ifBlank { goal }}"); return }
                if (mode == "task" && step > 60) { finish("60 step ho gaye par kaam poora nahi hua, rok diya."); return }
                val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
                fun px(v: Float) = (v.coerceIn(1f, 99f) / 100f) * w
                fun py(v: Float) = (v.coerceIn(1f, 99f) / 100f) * h
                for (a in dec.acts) {
                    if (stopFlag) break
                    when (a.t) {
                        "tap" -> acc.gameTap(px(a.x), py(a.y))
                        "swipe" -> acc.gameSwipe(px(a.x), py(a.y), px(a.x2), py(a.y2), a.ms.coerceIn(80, 1200))
                        "hold" -> acc.gameHold(px(a.x), py(a.y), a.ms.coerceIn(150, 3000))
                        "wait" -> Thread.sleep(a.ms.coerceIn(50, 1500))
                        "back" -> acc.key("back")
                    }
                    Thread.sleep(60)
                }
                acc.hintLabel("GAME: " + dec.say.take(22))
                hist.add(dec.say.ifBlank { dec.acts.joinToString(",") { it.t } })
                if (hist.size > 12) hist.removeAt(0)
                Thread.sleep(120)
            }
            finish("Theek hai, rok diya. $step step khele.")
        } catch (e: Exception) {
            finish("Kuch gadbad hui, rok diya: ${e.message?.take(80)}")
        } finally { running = false }
    }
}

/** "Tap the History button" by voice: one precise, verified tap on the right element, an honest report, and it works with no AI key at all. */
object ScreenTap {
    private val VERB = Regex("(?<![\\p{L}\\p{M}])(tap|tape|type|take|tek|tab|teep|click|clik|press|fresh|fress|pres|presh|prass|touch|select|play|chalao|chala|dabao|dabana|daba|dabaye|\u0926\u092c\u093e\u0913|\u091f\u0948\u092a|\u0915\u094d\u0932\u093f\u0915)(?![\\p{L}\\p{M}])")
    private val UI = Regex("(?<![\\p{L}\\p{M}])(button|icon|option|menu|dots?|screen|dikh\\w*)(?![\\p{L}\\p{M}])")
    private val SUFFIX = Regex("^(?:screen (?:par|pe|per) )?(.+?) (?:par|per|pe|ko|on) (?:tap|type|take|click|press|touch|select|dabao|daba|dabana)(?: kar| karo| kardo| kar do| kar de| de| do)?$")
    private val PREFIX = Regex("^(?:tap|tape|click|press|fresh|touch|dabao|select)(?: on| to| tu| par| pe| per)? (.+)$")
    private val ENTER = Regex("(?<![\\p{L}\\p{M}])(dal|dalo|daal|daalo|enter|likho|likh|bharo|put|dijiye)(?![\\p{L}\\p{M}])")
    private val NUMW = mapOf("zero" to "0", "shunya" to "0", "sifar" to "0", "one" to "1", "two" to "2", "three" to "3", "tree" to "3", "teen" to "3", "four" to "4", "char" to "4", "chaar" to "4", "five" to "5", "paanch" to "5", "panch" to "5",
        "six" to "6", "chhe" to "6", "chhah" to "6", "che" to "6", "seven" to "7", "saat" to "7", "eight" to "8", "ate" to "8", "aath" to "8", "nine" to "9", "nau" to "9")
    private val AMBIG = setOf("tu", "to", "too", "tou")
    private val FILL = setOf("password", "pin", "passcode", "code", "liye", "for", "number", "digit", "digits", "dal", "dalo", "daal", "daalo", "enter", "likho", "likh", "bharo", "put", "fresh", "fress", "pres", "presh", "prass", "dijiye", "is", "iss", "isko", "ka", "ke", "ki")
    private val READ = Regex("(screen (padh|padho|read|batao|bata)|read (the |this )?screen|screen (par|pe|per) kya|kya dikh raha|kya likha|screen kya|what is on (the )?screen)")
    private val DROP = setOf("jo", "dikh", "dikha", "dikhai", "dikhaai", "dikhe", "diya", "raha", "rahi", "rahe", "hai", "hain", "button", "use", "usse", "isko", "isse", "iska", "uske", "uska", "uski", "ise", "type", "take", "tek", "tab", "teep", "tape",
        "press", "tap", "click", "clik", "touch", "select", "play", "chalao", "chala", "kar", "karo", "kardo", "de", "do", "dabao", "dabana", "daba", "dabaye", "pe", "par", "per", "ko", "ka", "ki", "ke", "wala", "wale", "wali", "screen", "ek", "aur", "bhi", "the", "a", "on", "this", "that", "please", "toh", "to", "ab", "abhi", "yahan", "yaha", "mein", "me", "se", "tu", "icon", "option")
    private val SYS = setOf("back", "home", "recents", "recent", "power", "volume", "enter", "lock", "screenshot", "notification", "notifications", "wifi", "bluetooth", "torch", "flashlight", "brightness")
    private val SYSKEY = mapOf(
        "recents" to setOf("recent", "recents", "rescent", "rescents", "resent", "overview", "switcher"),
        "back" to setOf("back", "peeche", "piche", "wapas", "vapas"),
        "home" to setOf("home"),
        "notifications" to setOf("notification", "notifications"),
        "screenshot" to setOf("screenshot"))

    /** "recent button", "tape rescent button", "home button": phone keys, not something to look for on the screen. */
    fun systemKey(t: String): String? {
        val toks = words(t).filter { it !in DROP && it !in setOf("app", "apps", "the", "d", "da", "di", "mein", "me") }
        if (toks.isEmpty()) return null
        return SYSKEY.entries.firstOrNull { (_, set) -> toks.all { it in set } }?.key
    }

    private val DEVA = mapOf('अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u", 'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऋ' to "ri",
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ं' to "n", 'ँ' to "n", 'ः' to "h", '्' to "", '़' to "",
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l")

    /** A sound skeleton that lets "सेटिंग्स" and "settings" (or "हिस्ट्री" and "history") meet: letters only, no vowels, no doubles. */
    private fun skeleton(w: String): String {
        val sb = StringBuilder()
        for (ch in w.lowercase()) sb.append(DEVA[ch] ?: ch.toString())
        return sb.toString().replace("ph", "f").replace('w', 'v').replace('c', 'k').replace('q', 'k').replace('z', 'j').replace('x', 'k')
            .filter { it !in "aeiouyh" }.replace(Regex("(.)\\1+"), "$1")
    }

    private val SOFT = setOf("video", "videos", "item", "result", "wala", "wali", "one")
    private val ORD = mapOf("pahli" to 1, "pehli" to 1, "pahla" to 1, "pehla" to 1, "first" to 1, "1st" to 1, "dusri" to 2, "doosri" to 2, "dusra" to 2, "doosra" to 2, "second" to 2, "2nd" to 2,
        "teesri" to 3, "tisri" to 3, "teesra" to 3, "third" to 3, "3rd" to 3, "chauthi" to 4, "chautha" to 4, "fourth" to 4, "4th" to 4, "paanchvi" to 5, "panchvi" to 5, "fifth" to 5, "5th" to 5, "last" to -1, "aakhri" to -1, "akhri" to -1, "aakhiri" to -1, "antim" to -1)

    fun wantsRead(t: String) = READ.containsMatchIn(t)

    /** "258", "2 5 8", "press two", "password ke liye 258 dal": the digits to enter, or null when the sentence is not only about digits. */
    fun digitsOf(t: String): String? {
        val sb = StringBuilder(); var ambig = 0
        val ws = words(t)
        val allowAmbig = ws.any { it == "screen" || it == "number" || it == "digit" || it == "digits" } && ws.none { it == "password" || it == "passcode" || it == "pin" || it == "use" }
        for (w in ws) {
            when {
                w.all { it.isDigit() } -> sb.append(w)
                NUMW.containsKey(w) -> sb.append(NUMW[w])
                w in AMBIG && allowAmbig -> ambig++
                w in DROP || w in FILL -> {}
                else -> return null
            }
        }
        if (sb.isEmpty() && ambig == 1) sb.append('2')
        return sb.toString().takeIf { it.isNotEmpty() && it.length <= 12 }
    }

    /** Presses the digits on an on-screen keypad one by one (or types them into the focused field when there is no keypad). The digits are never repeated in the reply. */
    private fun enterDigits(acc: JarvisAccessibility, digits: String): String {
        var done = 0
        for (ch in digits) {
            val items = acc.screenItems()
            val key = items.filter { it.clickable && (it.label.trim() == ch.toString() || Regex("^$ch\\b.{0,12}$").matches(it.label.trim())) }.minByOrNull { it.cy }
            if (key == null) {
                if (done == 0 && acc.typeText(digits)) return "Typed ${digits.length} digit(s) into the field."
                return if (done == 0) "I could not find a keypad on this screen." else "Entered $done of ${digits.length} digits; the next key was not found."
            }
            if (!acc.tapNode(key.node).delivered) return "Entered $done of ${digits.length} digits; a key could not be tapped."
            done++
            try { Thread.sleep(140) } catch (_: Exception) { }
        }
        return "Entered ${digits.length} digit(s)."
    }

    /** The thing to tap, or null when the sentence is not a tap command. */
    fun target(t: String): String? {
        if (t.split(" ").size !in 2..18) return null
        if (digitsOf(t) != null && (VERB.containsMatchIn(t) || ENTER.containsMatchIn(t) || Regex("password|passcode|\\bpin\\b").containsMatchIn(t))) return t
        if (VERB.containsMatchIn(t) && UI.containsMatchIn(t)) return t
        val cand = SUFFIX.find(t)?.groupValues?.get(1) ?: PREFIX.find(t)?.groupValues?.get(1) ?: return null
        val first = cand.trim().split(" ").firstOrNull().orEmpty()
        if (first in SYS) return null
        return cand
    }

    fun isTapCommand(t: String): Boolean = target(t) != null

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
    private fun stem(w: String) = if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w
    private fun has(label: List<String>, q: String): Boolean {
        val b = stem(q)
        val bs = skeleton(b)
        return label.any {
            val a = stem(it)
            a == b || (b.length >= 3 && a.startsWith(b)) || (a.length >= 4 && b.startsWith(a)) || (a.length >= 5 && b.length >= 5 && Fuzzy.lev(a, b) <= 1) ||
                // across scripts (Hindi label, English words or the other way round): compare how they sound
                ((a.any { c -> c.code > 127 } || b.any { c -> c.code > 127 }) && bs.length >= 3 && skeleton(a).let { s -> s == bs || (s.length >= 4 && Fuzzy.lev(s, bs) <= 1) })
        }
    }

    /** Picks the element by words, ordinal ("first", "pahli", "last") and type, with no AI. */
    private fun pickOffline(t: String, items: List<JarvisAccessibility.ScreenItem>): JarvisAccessibility.ScreenItem? {
        val toks = words(t)
        var ord = 0
        val hard = ArrayList<String>()
        for (w in toks) { val o = ORD[w]; if (o != null) { if (ord == 0) ord = o; continue }; if (w in DROP || w in SOFT) continue; if (w.length >= 2 || w[0].isDigit()) hard.add(w) }
        val wantsPlay = Regex("(?<![\\p{L}\\p{M}])(play|chalao|chala)(?![\\p{L}\\p{M}])").containsMatchIn(t)
        if (hard.isEmpty() && ord == 0) return null
        val cands = items.filter { it.clickable && it.label.isNotBlank() }
        val scored = cands.map { it to hard.count { q -> has(words(it.label), q) } }
        val min = if (hard.isEmpty()) 0 else maxOf(1, Math.ceil(hard.size * 0.5).toInt())
        var ok = scored.filter { it.second >= min && (hard.isEmpty() || it.second > 0) }.map { it }
        if (ok.isEmpty()) return null
        if (wantsPlay) ok.filter { it.first.label.contains("play", true) }.takeIf { it.isNotEmpty() }?.let { ok = it }
        val best = ok.maxOf { it.second }
        val top = ok.filter { it.second == best }.map { it.first }.sortedWith(compareBy({ it.cy }, { it.cx }))
        val dedup = ArrayList<JarvisAccessibility.ScreenItem>()
        for (c in top) if (dedup.none { Math.abs(it.cx - c.cx) < 12 && Math.abs(it.cy - c.cy) < 12 }) dedup.add(c)
        if (ord != 0) return if (ord > 0) dedup.getOrNull(ord - 1) else dedup.lastOrNull()
        return dedup.firstOrNull()
    }

    private fun report(label: String, o: JarvisAccessibility.TapOutcome): String = when {
        o.verified -> "Tapped \"$label\"."
        o.delivered -> "I tapped \"$label\", but the screen did not respond. It may need a different action."
        else -> "I found \"$label\" but could not tap it (it is off-screen or blocked)."
    }

    private fun ground(raw: String, screen: String): Int? {
        val sys = "You pick which on-screen element the user means. The words come from voice recognition and may be in any language (Hindi, English, Hinglish or another), misspelled or garbled; the screen labels may be in a different language than the command, so match by meaning, not by spelling (for example 'histry patane' = History, 'chuj your file' = Choose your files, 'AI Z' = AI Chat, 'teen dot' = the three-dot More options/Menu icon). " +
            "Items are numbered: [n] label @x%,y% [tags]. Reply with ONE JSON object only: {\"i\":<item number or 0>,\"confidence\":<0 to 1>}. Pick the single element whose NAME best matches what the user said, preferring tappable ones. Use i=0 if nothing plausible matches. Never choose anything that pays, deletes or sends unless the user named it."
        val reply = AiChatEngine.quick("User said: \"$raw\"\n\nSCREEN:\n" + screen.take(9000), sys)
        val a = reply.indexOf('{'); val b = reply.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        val o = JSONObject(reply.substring(a, b + 1))
        return if (o.optDouble("confidence", 0.0) >= 0.55) o.optInt("i", 0).takeIf { it > 0 } else null
    }

    /** "What is on the screen" read out from the accessibility tree: no AI. */
    fun readScreen(): String {
        val acc = JarvisAccessibility.instance ?: return "Turn on Jarvis Control (Accessibility) in Setup to read the screen."
        val pkg = acc.foregroundPkg()
        val label = Device.installedApps().firstOrNull { it.pkg == pkg }?.label ?: pkg
        val seen = LinkedHashSet<String>()
        for (itm in acc.screenItems()) { val l = itm.label.trim(); if (l.length >= 2 && !l.startsWith("(")) seen.add(l.take(70)) }
        if (seen.isEmpty()) return "$label is open, but I cannot read any text on this screen."
        return "$label is open. I can see: " + seen.take(14).joinToString("; ") + "."
    }

    fun run(raw: String, t: String): String {
        val acc = JarvisAccessibility.instance ?: return "Turn on Jarvis Control (Accessibility) in Setup to control the screen."
        if (GameAgent.isBlocked(acc.foregroundPkg(), "")) return "This looks like a payment or banking app, so I did not tap anything."
        systemKey(target(t) ?: t)?.let { k -> return if (acc.key(k)) "Done." else "I could not do that on this phone." }
        digitsOf(t)?.let { if (VERB.containsMatchIn(t) || ENTER.containsMatchIn(t) || Regex("password|passcode|\\bpin\\b").containsMatchIn(t)) return enterDigits(acc, it) }
        val tgt = target(t) ?: t
        val toks = words(tgt)
        val hasOrd = toks.any { it in ORD }
        val ph = toks.filter { it !in DROP && it !in ORD }.joinToString(" ")
        // 1) one exact, unambiguous name on screen
        val m = if (ph.isNotBlank() && !hasOrd) acc.bestMatch(ph) else null
        if (m != null && m.score >= 85 && m.runnerUp <= m.score - 10) return report(m.label, acc.tapNode(m.node))
        // 2) words / first / last / type matching on the visible items (no AI needed)
        val items = acc.screenItems()
        val off = pickOffline(tgt, items)
        if (off != null) return report(off.label.take(60), acc.tapNode(off.node))
        // 3) AI picks the element when a key is available
        val screen = acc.readScreen()
        val pick = try { ground(raw, screen) } catch (_: Exception) { null }
        if (pick != null) {
            val label = acc.itemLabel(pick).ifBlank { "item $pick" }
            acc.clickIndex(pick)
            return report(label, acc.lastTap)
        }
        if (m != null && m.score >= 72) return report(m.label, acc.tapNode(m.node))
        return "I could not find \"${ph.ifBlank { raw }}\" on this screen. I can see: " + acc.visibleLabels(8) + "."
    }
}
