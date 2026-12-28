package com.bhupendra.jarvis

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Notifications read-out with privacy rules, OTP, accept/reject, screen questions, text copy and video watching. Direct phone work, no AI unless a picture must be understood. */
object Assist2 {
    private val otpRx = Regex("""(?i)\b(otp|one[- ]?time|verification|verify|passcode|security code|login code|code)\b""")
    private val digitsRx = Regex("""(?<!\d)\d{4,8}(?!\d)""")
    private val personalRx = Regex("""(?i)(a/c|\baccount\b|\bacct\b|\bcard\b|debited|credited|\bbalance\b|\bupi\b|aadhaar|aadhar|\bifsc\b|\bcvv\b|\bpassword\b)|\b\d{10,16}\b""")
    @Volatile private var lastRead: Notes.Note? = null
    @Volatile private var lastReadAt = 0L
    @Volatile var lastCopied = ""

    private fun isOtp(n: Notes.Note) = otpRx.containsMatchIn(n.title + " " + n.text) && digitsRx.containsMatchIn(n.text)

    private fun media(text: String): String? {
        val s = text.trim().lowercase()
        if (s.length > 40) return null
        return when {
            s.contains("photo") || s.contains("\uD83D\uDCF7") || s == "image" -> "ek photo bheji hai"
            s.contains("video") || s.contains("\uD83C\uDFA5") -> "ek video bheji hai"
            s.contains("voice message") || s.contains("audio") || s.contains("\uD83C\uDFA4") -> "ek voice message bheja hai"
            s.contains("document") || s.contains("pdf") || s.contains("\uD83D\uDCC4") -> "ek document bheja hai"
            s.contains("sticker") || s.contains("gif") -> "ek sticker bheja hai"
            else -> null
        }
    }

    private fun brief(n: Notes.Note): String {
        val who = n.title.ifBlank { "koi" }
        if (isOtp(n)) return "${n.app} par $who ki taraf se OTP aaya hai."
        if (personalRx.containsMatchIn(n.text)) return "${n.app} par $who ka message aaya hai, usme personal ya account ki jaankari hai, isliye nahi padh raha."
        media(n.text)?.let { return "${n.app} par $who ne $it." }
        return "${n.app} par $who ne likha: ${n.text.take(120)}."
    }

    private fun vis(p: String): String = try { Brain.visionAsk(p) } catch (e: Exception) { e.message ?: "Screen dekh nahi paya." }

    private fun recent(at: Long, ms: Long = 180_000L) = at > 0L && System.currentTimeMillis() - at < ms

    fun readOut(app: String? = null): String {
        if (!Notes.enabled) return Notes.readOut()
        var list = Notes.snapshot().reversed()
        if (app != null) list = list.filter { it.app.lowercase().contains(app) || it.pkg.lowercase().contains(app) }
        list = list.take(3)
        if (list.isEmpty()) return if (app == null) "Koi naya message nahi hai." else "$app par koi naya message nahi hai."
        lastRead = list.first(); lastReadAt = System.currentTimeMillis()
        return list.joinToString(" ") { brief(it) }
    }

    fun readFull(): String {
        val n = lastRead ?: return "Pehle 'kya aaya' boliye."
        return "${n.app}, ${n.title}: ${n.text}"
    }

    fun otpNow(): String {
        if (!Notes.enabled) return Notes.readOut()
        val n = Notes.snapshot().reversed().firstOrNull { isOtp(it) && recent(it.time, 15 * 60_000L) } ?: return "Abhi koi OTP nahi aaya."
        val code = digitsRx.find(n.text)?.value ?: return "OTP nahi mil paya."
        return "OTP ye hai: ${code.toCharArray().joinToString(" ")}. ${n.app}, ${n.title}."
    }

    private fun respond(accept: Boolean): String {
        val yes = Regex("""(?i)accept|confirm|approve|allow|follow back""")
        val no = Regex("""(?i)reject|decline|deny|ignore|delete|dismiss|cancel""")
        val rx = if (accept) yes else no
        if (Notes.enabled) {
            for (n in Notes.snapshot().reversed().take(6)) {
                val a = n.actions.firstOrNull { act -> act.remoteInputs.isNullOrEmpty() && rx.containsMatchIn(act.title?.toString().orEmpty()) } ?: continue
                try { a.actionIntent.send(); return (if (accept) "Accept kar diya: " else "Reject kar diya: ") + n.app + ", " + n.title + "." } catch (_: Exception) { }
            }
        }
        val acc = JarvisAccessibility.instance ?: return "Notification mein button nahi mila, aur Accessibility on nahi hai."
        val words = if (accept) listOf("accept", "confirm", "approve") else listOf("reject", "decline", "delete", "ignore")
        for (w in words) if (acc.clickTextSmart(w)) return if (accept) "Accept kar diya." else "Reject kar diya."
        return "Screen par ya notification mein ${if (accept) "accept" else "reject"} ka button nahi mila."
    }

    private fun clipText(): String {
        if (lastCopied.isNotBlank()) return lastCopied
        return try { ((JarvisApp.app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text ?: "").toString() } catch (_: Exception) { "" }
    }

    fun route(t: String, raw: String): String? {
        val words = t.split(" ").size
        if (words <= 9 && Regex("""\botp\b""").containsMatchIn(t) && Regex("""kya|batao|bata|bolo|what|read|padho|sunao|dikhao|hai|number|code""").containsMatchIn(t) &&
            !Regex("""send|bhej|generate|resend|nahi|aaya nahi""").containsMatchIn(t)) return otpNow()
        if (recent(lastReadAt) && Regex("""^(pura|poora|puri|full|saara|sara|complete)( message| msg| notification)?( ko)?( padho| padh| padh do| padh de| batao| bata| bata do| read| sunao)?( do| de)?$""").matches(t)) return readFull()
        Regex("""^(whatsapp|watsapp|instagram|insta|telegram|gmail|sms|messages|facebook|messenger|twitter|snapchat)\s+(par|pe|per|ka|ke|ki|on)\s+(kya|koi|new|naya|message|msg|notification).*$""").find(t)?.let {
            val a = it.groupValues[1].let { x -> if (x == "watsapp") "whatsapp" else if (x == "insta") "instagram" else x }
            return readOut(a)
        }
        if (words <= 8 && Regex("""notification|notifications|notif|message aaya|msg aaya|kya aaya|naya message|new message|new messages|koi message|kya message""").containsMatchIn(t) &&
            Regex("""padho|read|sunao|batao|kya aaya|aaya|new|naya|koi|kya""").containsMatchIn(t) && !t.contains("settings")) return readOut()
        if (Regex("""^(accept|approve|confirm|allow|reject|decline|deny|ignore)( kar do| karo| kar de| kar dena| it| this| kar)?$""").matches(t) ||
            Regex("""^(is|isko|ise|ye|yeh)( request| invite)?( ko)? (accept|reject|decline|approve)( kar do| karo| kar de)?$""").matches(t))
            return respond(Regex("""accept|approve|confirm|allow""").containsMatchIn(t))

        val acc = JarvisAccessibility.instance
        if (Regex("""^select all( text)?( karo| kar do)?$|(poora|pura|saara|sara|sab|all|whole|entire|full).{0,15}(text|likha|content)""").containsMatchIn(t) && Regex("""select|copy""").containsMatchIn(t) && words <= 10) {
            if (acc == null) return "Is kaam ke liye Accessibility on karein."
            val wantCopy = t.contains("copy")
            if (acc.editAction("select_all")) { if (wantCopy) acc.editAction("copy"); return "Select kar diya." }
            val all = acc.allVisibleText()
            if (all.isBlank()) return "Screen par text nahi mila."
            lastCopied = all
            return Device.copyText(all).let { "Screen ka poora text copy kar diya (${all.length} akshar)." }
        }
        val cp = Regex("""^(?:copy|copy karo|copy kar do)\s+(.+)$""").find(t) ?: Regex("""^(.+?)\s+(?:ko\s+)?copy(?:\s+(?:karo|kar do|kar de))?$""").find(t)
        if (cp != null && words <= 12) {
            val fullLine = Regex("""\b(line|para|paragraph|pura|poora|sentence)\b""").containsMatchIn(cp.groupValues[1])
            val phrase = cp.groupValues[1].replace(Regex("""\b(line|para|paragraph|word|sirf|pura|poora|ko|ka|ki|sentence)\b"""), " ").replace(Regex("\\s+"), " ").trim()
            if (phrase.length >= 2 && phrase !in setOf("this", "it", "ye", "yeh", "is", "isko", "ise", "text", "link")) {
                if (acc == null) return "Is kaam ke liye Accessibility on karein."
                val node = acc.textContaining(phrase) ?: return "'$phrase' screen par nahi mila."
                val out = if (fullLine) node else phrase
                lastCopied = out
                Device.copyText(out)
                return "Copy kar diya: ${out.take(60)}"
            }
        }
        if (Regex("""(copy|copied).*(google|youtube|amazon|flipkart|maps|chrome|browser).*(search|dhundo|khojo|khoj)""").containsMatchIn(t) ||
            Regex("""(google|youtube|amazon|flipkart|maps).*(par|pe|per).*(copy|copied).*(search|dhundo|khojo)""").containsMatchIn(t)) {
            val q = clipText().trim()
            if (q.isEmpty()) return "Pehle kuch copy kijiye."
            val enc = Uri.encode(q.take(200))
            val url = when {
                t.contains("youtube") -> "https://www.youtube.com/results?search_query=$enc"
                t.contains("amazon") -> "https://www.amazon.in/s?k=$enc"
                t.contains("flipkart") -> "https://www.flipkart.com/search?q=$enc"
                t.contains("maps") -> "https://www.google.com/maps/search/$enc"
                else -> "https://www.google.com/search?q=$enc"
            }
            if (!Device.launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))) return "Search nahi khul paya."
            try { Thread.sleep(3500) } catch (_: Exception) { }
            val r = vis("Ye search results ka screenshot hai. Top 5 results ke naam aur har ek ek chhoti line mein Hinglish mein batao.")
            return "'${q.take(40)}' search kiya. $r"
        }

        val notThis = Regex("""\b(open|khol|kholo|search|share|send|bhej|copy|select|tap|click|scroll|swipe|close|band|watch|volume|brightness|play|chalao)\b""")
        if (ScreenWatch.hasFrames() && words <= 20 && Regex("""video|isme|usme|is mein|us mein|\bwo\b|\bwoh\b|\bye\b|\byeh\b""").containsMatchIn(t) &&
            Regex("""kaun|kya|kis|kon|konsa|kaunsa|kitne|kahan|who|what|which|how|batao|bata|describe|analysis|detail|pehchan""").containsMatchIn(t) && !notThis.containsMatchIn(t)) return ScreenWatch.ask(raw)
        if (words <= 8 && Regex("""(video|reel|clip).*(dekho|dekh|dekhna|dekhlo|watch)|(dekho|dekh|watch).*(video|reel|clip)""").containsMatchIn(t) && !Regex("""search|open|play|chalao|khol""").containsMatchIn(t)) return ScreenWatch.start()
        if (Regex("""^(dekhna band|watch stop|stop watching|dekhna bandh|video dekhna band)( karo| kar do)?$""").matches(t)) return ScreenWatch.stop()

        val imgWord = Regex("""\b(image|photo|pic|picture|tasveer)\b""")
        if (words <= 12 && imgWord.containsMatchIn(t) && Regex("""\b(search|dhundo|dhundh|khojo|khoj|lens|google)\b""").containsMatchIn(t) && !t.contains("generate")) {
            val name = vis("Is screenshot mein sabse mukhya image ya cheez kya hai? Google par search karne ke liye sirf 3 se 7 shabd ka naam ya vivaran do, aur kuch nahi.").trim().trim('"').take(120)
            if (name.isEmpty() || name.startsWith("Screen") || name.startsWith("AI")) return name.ifEmpty { "Image samajh nahi aayi." }
            return if (Device.launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(name))))) "Google par '$name' search kar diya." else "Search nahi khul paya."
        }
        if (words in 3..14 && Regex("""\b(image|photo|pic|picture|tasveer|video|screen|page)\b""").containsMatchIn(t) &&
            Regex("""baare|bare|about|describe|batao|bata\b|kya hai|kaun|samjha|explain|kya dikh|analysis|detail""").containsMatchIn(t) && !notThis.containsMatchIn(t) && !t.contains("notification"))
            return vis("Is Android screenshot ko dhyan se dekho aur user ke sawal ka jawab Hinglish mein do. Sawal: \"$raw\". Screen par jo image, video ya text ho uske baare mein batao: kya hai, kaun hai (agar pehchan sako), kya ho raha hai. Chhota aur seedha jawab do.")
        return null
    }
}

/** Takes a screenshot every few seconds while a video plays, then answers questions about all the frames at once. */
object ScreenWatch {
    private val frames = ArrayList<ByteArray>()
    @Volatile private var running = false
    @Volatile private var lastAt = 0L

    fun hasFrames() = synchronized(frames) { frames.isNotEmpty() } && System.currentTimeMillis() - lastAt < 20 * 60_000L

    fun start(): String {
        if (running) return "Pehle se dekh raha hoon."
        val acc = JarvisAccessibility.instance ?: return "Is kaam ke liye Accessibility on karein."
        if (android.os.Build.VERSION.SDK_INT < 30) return "Ye Android 11 ya upar par hi chalta hai."
        synchronized(frames) { frames.clear() }
        running = true; lastAt = System.currentTimeMillis()
        Thread {
            var interval = 2000L
            val t0 = System.currentTimeMillis()
            try {
                while (running && System.currentTimeMillis() - t0 < 5 * 60_000L) {
                    val bmp = acc.screenshotBitmap()
                    if (bmp != null) {
                        val w = 512; val h = (bmp.height * w / bmp.width.toFloat()).toInt().coerceAtLeast(1)
                        val sm = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
                        val bo = java.io.ByteArrayOutputStream()
                        sm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, bo)
                        if (sm !== bmp) sm.recycle()
                        bmp.recycle()
                        synchronized(frames) {
                            frames.add(bo.toByteArray())
                            if (frames.size > 40) { var i = frames.size - 2; while (i >= 1) { frames.removeAt(i); i -= 2 }; interval *= 2 }
                        }
                        lastAt = System.currentTimeMillis()
                    }
                    Thread.sleep(interval)
                }
            } catch (_: Exception) { }
            running = false
        }.start()
        return "Dekh raha hoon. Video khatam ho jaye to sawal puchiye ya 'dekhna band' boliye."
    }

    fun stop(): String { running = false; return "Dekhna band kar diya." }

    fun ask(q: String): String {
        running = false
        val copy = synchronized(frames) { frames.toList() }
        if (copy.isEmpty()) return "Abhi koi video dekha nahi."
        return Brain.askImages("Ye ek video ke screenshots hain (samay ke kram mein). Poori video samajhkar user ke sawal ka jawab Hinglish mein do: \"$q\". Log, jaanwar, cheezein (phone, watch, kapde waghera), jagah aur kya ho raha hai, sab dhyan se batao. Agar pehchan pakki nahi to saaf kaho.", copy)
    }
}
