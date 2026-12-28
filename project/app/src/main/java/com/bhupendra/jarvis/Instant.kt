package com.bhupendra.jarvis

/** Commands that run straight on the phone: no Gemini, no internet. Returns null when the text needs the AI. */
object Fuzzy {
    fun lev(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}

object Instant {
    private val nextTrack = Regex("^(?:(?:hey jarvis|jarvis|please|big boss)\\s*[:,]?\\s+)*(?:(?:change|skip) (?:the |d |this )?(?:song|track|gaana|gana)|(?:play )?(?:the )?next (?:song|track|gaana|gana)|(?:agla|agli) (?:gaana|gana|song)(?: chalao| baja do)?|(?:gaana|gana|song) (?:badlo|change karo)|अगला गाना(?: चलाओ)?)$", RegexOption.IGNORE_CASE)
    private val nextWords = setOf("next", "agla", "agli", "agle", "skip", "change", "dusra", "dusri", "badlo", "forward")
    private val songWords = setOf("song", "songs", "track", "gaana", "gana", "gaane", "music", "gaanaa", "सॉन्ग", "गाना", "गाने", "गीत")
    private val fillerWords = setOf("jarvis", "hey", "hi", "please", "plz", "big", "boss", "play", "the", "this", "a", "an", "to", "kar", "karo", "do", "de", "dena", "chalao", "chala", "baja", "bajao", "can", "you", "ab", "ko", "ek", "aur", "now", "it", "na", "ya", "yaar", "the", "one", "ka", "ki", "ke", "wala", "wali", "अब", "चलाओ", "बजाओ", "कर", "दो", "अगला")
    fun isNextTrack(text: String): Boolean {
        val t = text.trim().trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")
        if (nextTrack.matches(t)) return true
        val words = t.lowercase().split(' ', ',').map { it.trim('.', '!', '?', ',') }.filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 8) return false
        val hasNext = words.any { it in nextWords }
        val hasSong = words.any { it in songWords }
        val hasPlay = words.any { it == "play" || it == "chalao" || it == "bajao" || it == "baja" }
        if (!hasNext || !(hasSong || hasPlay)) return false
        return words.all { it in nextWords || it in songWords || it in fillerWords }
    }

    /** "WhatsApp par Bhupendra ko hi bhejo", "send hi to Bhupendra on WhatsApp" -> (name, message); null if not such a command. */
    fun parseWhatsApp(text: String): Pair<String, String>? {
        var t = text.trim().trimEnd('.', '!', '?', '।').replace(Regex("\\s+"), " ")
        if (!Regex("(?i)whats\\s?app|watsapp|whatsup|व्हाट्सएप|वाट्सएप").containsMatchIn(t)) return null
        t = t.replace(Regex("(?i)^(?:(?:hey |ok )?jarvis\\s*[:,]?\\s+)+"), "")
        t = t.replace(Regex("(?i)^(?:please\\s+)?(?:open|kholo|khol)\\s+(?:whats\\s?app|watsapp)\\s+(?:and|aur|phir|then)\\s+"), "")
        val app = "(?:whats\\s?app|watsapp|whatsup|व्हाट्सएप|वाट्सएप)"
        val sendW = "(?:bhejo|bhej do|bhej de|bhejna|bhej|send karo|send kar do|send kar de|likho|likh do|kar do|भेजो|भेज दो)"
        val pats = listOf(
            Regex("(?i)^$app\\s+(?:par|pe|per|pr|me|mein|on)\\s+(.+?)\\s+(?:ko|ke liye|को)\\s+(.+?)\\s+$sendW$"),
            Regex("(?i)^(.+?)\\s+(?:ko|को)\\s+$app\\s+(?:par|pe|per|pr|me|mein|on)?\\s*(.+?)\\s+$sendW$"),
            Regex("(?i)^(?:send|text|message)\\s+(.+?)\\s+to\\s+(.+?)\\s+(?:on|in|via|through|par|pe|per)\\s+$app$"),
            Regex("(?i)^(?:send|text|message)\\s+(?:a\\s+)?(?:whatsapp\\s+)?(?:message\\s+)?(?:of\\s+)?(.+?)\\s+to\\s+(.+)$")
        )
        for ((idx, r) in pats.withIndex()) {
            val m = r.find(t) ?: continue
            var who: String; var msg: String
            if (idx == 0 || idx == 1) { who = m.groupValues[1]; msg = m.groupValues[2] }
            else { msg = m.groupValues[1]; who = m.groupValues[2] }
            who = who.replace(Regex("(?i)\\s+(?:on|in|par|pe|per)\\s+$app$"), "").replace(Regex("(?i)^(?:to|mr\\.?|mrs\\.?)\\s+"), "").trim()
            msg = msg.replace(Regex("(?i)\\s*$app\\s*(?:par|pe|per|on)?\\s*"), " ").trim().trim('"', '\'')
            if (who.isEmpty() || msg.isEmpty()) continue
            msg = when (msg.lowercase()) { "hay", "he", "hii", "hiii", "hai", "hye" -> "Hi"; else -> msg }
            return Pair(who.replaceFirstChar { it.uppercase() }, msg.replaceFirstChar { it.uppercase() })
        }
        return null
    }

    @Volatile private var pendingMusicUntil = 0L
    private fun randomSong() = listOf("vaaste dhvani bhanushali", "ilahi arijit singh", "heeriye jasleen royal", "kesariya arijit singh").random()

    private val DEVA_TOKENS = mapOf("लॉक" to "lock", "कर" to "kar", "दो" to "do", "करो" to "karo", "मेरा" to "mera", "मेरी" to "meri", "बाएं" to "left", "बाएँ" to "left", "बायें" to "left", "दाएं" to "right", "दाएँ" to "right", "दायें" to "right", "स्वाइप" to "swipe", "क्लोज" to "close", "थे" to "the", "एप्प" to "app", "एप" to "app", "ऐप" to "app", "बैक" to "back", "वापस" to "back",
        "जाओ" to "jao", "जाइए" to "jao", "स्क्रीन" to "screen", "सभी" to "all", "सब" to "all", "रिसेंट" to "recent", "स्क्रॉल" to "scroll",
        "नीचे" to "down", "ऊपर" to "up", "क्लिक" to "click", "टैप" to "tap", "दबाओ" to "dabao", "पर" to "par", "पे" to "par", "को" to "ko", "का" to "ka", "की" to "ki",
        "नेट" to "net", "इंटरनेट" to "internet", "ओं" to "on", "ओन" to "on", "चालु" to "on", "चालू" to "on", "ऑफ" to "off", "ओफ" to "off", "बन्द" to "off",
        "मिनट" to "minute", "मिनिट" to "minute", "घंटे" to "ghante", "घंटा" to "ghanta", "घण्टे" to "ghante", "बाद" to "baad", "कल" to "kal", "आज" to "aaj", "परसों" to "parso",
        "बजे" to "baje", "सुबह" to "subah", "सवेरे" to "savere", "दोपहर" to "dopahar", "शाम" to "shaam", "रात" to "raat", "याद" to "yaad", "दिलाना" to "dilana",
        "दिलाओ" to "dilao", "दिला" to "dila", "आधे" to "aadhe", "आधा" to "aadha", "डेढ़" to "dedh", "डेढ" to "dedh", "ढाई" to "dhai", "सवा" to "sawa", "पौन" to "pauna",
        "सेकंड" to "second", "दिन" to "din", "रोज" to "roz", "रोज़" to "roz", "हर" to "har", "तारीख" to "tarikh", "तारीख़" to "tarikh", "बताना" to "batana", "बता" to "bata",
        "देना" to "dena", "भेजना" to "bhejna", "स्टेटस" to "status", "सोमवार" to "somvar", "मंगलवार" to "mangalvar", "बुधवार" to "budhvar", "गुरुवार" to "guruvar",
        "शुक्रवार" to "shukravar", "शनिवार" to "shanivar", "रविवार" to "ravivar", "दिसंबर" to "december", "जनवरी" to "january", "फरवरी" to "february", "मार्च" to "march",
        "अप्रैल" to "april", "मई" to "may", "जून" to "june", "जुलाई" to "july", "अगस्त" to "august", "सितंबर" to "september", "अक्टूबर" to "october", "नवंबर" to "november",
        "एक" to "ek", "तीन" to "teen", "चार" to "char", "पांच" to "paanch", "पाँच" to "paanch", "छह" to "chhe", "छः" to "chhe", "सात" to "saat", "आठ" to "aath", "नौ" to "nau",
        "दस" to "das", "ग्यारह" to "gyarah", "बारह" to "barah", "पंद्रह" to "pandrah", "बीस" to "bees", "तीस" to "tees", "चालीस" to "chalis", "पचास" to "pachas",
        "कंटिन्यू" to "continue", "कंटीन्यू" to "continue", "कन्टिन्यू" to "continue", "मोड" to "mode", "लगातार" to "lagatar")
    @Volatile var leftover: String? = null
    private val DEVA_SORTED by lazy { DEVA.entries.sortedByDescending { it.key.length }.map { it.key to it.value } }
    private val VOCAB = listOf("bluetooth", "wifi", "torch", "flashlight", "volume", "brightness", "battery", "screenshot", "notification", "settings", "airplane",
        "location", "hotspot", "camera", "youtube", "instagram", "whatsapp", "spotify", "music", "search", "vibrate", "silent", "previous", "pause", "navigate",
        "directions", "mobile", "internet", "charging", "accessibility", "storage", "language", "google", "launch", "gallery", "calculator", "charge")
    private val NOSNAP = setOf("touch", "watch", "match", "north", "speak", "lunch", "latch", "which", "price")

    private fun snap(t: String) = t.split(" ").joinToString(" ") { w ->
        if (w.length < 5 || !w.all { it in 'a'..'z' } || w in VOCAB || w in NOSNAP) w
        else VOCAB.firstOrNull { v -> kotlin.math.abs(v.length - w.length) <= 2 && Fuzzy.lev(v, w) <= (if (w.length >= 8) 2 else 1) } ?: w
    }

    private val DEVA = mapOf(
        "यूट्यूब म्यूजिक" to "youtube music", "यूट्यूब म्यूज़िक" to "youtube music", "यूट्यूब" to "youtube", "यू ट्यूब" to "youtube",
        "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "वाट्सएप" to "whatsapp", "वॉट्सऐप" to "whatsapp", "व्हाट्स ऐप" to "whatsapp",
        "इंस्टाग्राम" to "instagram", "फेसबुक" to "facebook", "क्रोम" to "chrome", "कैमरा" to "camera", "गैलरी" to "gallery",
        "सेटिंग्स" to "settings", "सेटिंग" to "settings", "मैप्स" to "maps", "जीमेल" to "gmail", "कैलकुलेटर" to "calculator",
        "घड़ी" to "clock", "क्लॉक" to "clock", "फोन" to "phone", "फ़ोन" to "phone", "म्यूजिक" to "music", "पेटीएम" to "paytm",
        "फोनपे" to "phonepe", "अमेज़न" to "amazon", "अमेजन" to "amazon", "टेलीग्राम" to "telegram", "स्पॉटिफाई" to "spotify",
        "जार्विस" to "jarvis", "जारविस" to "jarvis", "गूगल" to "google", "मैसेज" to "messages", "नोट्स" to "notes",
        "कैलेंडर" to "calendar", "फोटोज" to "photos", "ड्राइव" to "drive", "जीपे" to "gpay", "ज़ोमैटो" to "zomato", "जोमैटो" to "zomato",
        "ओपन" to "open", "खोलो" to "open", "खोलिए" to "open", "खोल दो" to "open", "खोल दे" to "open", "खोल" to "open", "चालू" to "on", "ऑन" to "on",
        "बंद" to "off", "ऑफ" to "off", "वाईफाई" to "wifi", "वाई-फाई" to "wifi", "वाइफाई" to "wifi", "ब्लूटूथ" to "bluetooth",
        "हॉटस्पॉट" to "hotspot", "लोकेशन" to "location", "टॉर्च" to "torch", "फ्लैश" to "torch", "फ़्लैश" to "torch",
        "वॉल्यूम" to "volume", "आवाज" to "volume", "आवाज़" to "volume", "ब्राइटनेस" to "brightness", "साइलेंट" to "silent",
        "वाइब्रेट" to "vibrate", "कॉल" to "call", "रास्ता" to "rasta", "नेविगेट" to "navigate", "बैटरी" to "battery", "समय" to "time",
        "चलाओ" to "chalao", "चला दो" to "chalao", "बजाओ" to "chalao", "बजा दो" to "chalao", "अगला" to "next", "पिछला" to "previous",
        "रुको" to "pause", "रोको" to "pause", "स्क्रीनशॉट" to "screenshot", "होम" to "home", "पीछे" to "back", "गाना" to "gaana", "गाने" to "gaana",
        "नमस्ते" to "namaste", "नमस्कार" to "namaste", "हैलो" to "hello", "हेलो" to "hello", "हाय" to "hi", "कैसे हो" to "kaise ho", "कैसा है" to "kaise ho", "धन्यवाद" to "thanks", "शुक्रिया" to "thanks", "कौन हो" to "kaun ho", "अलविदा" to "bye", "एयरप्लेन" to "airplane", "फ्लाइट मोड" to "airplane mode", "डिस्टर्ब" to "disturb",
        "वाई फाई" to "wifi", "वाइ फाइ" to "wifi", "वाई फाय" to "wifi", "वायफाय" to "wifi", "वाईफाय" to "wifi", "ब्लू टूथ" to "bluetooth",
        "मोबाइल डेटा" to "mobile data", "डेटा" to "data", "डाटा" to "data"
    )
    private val FILLER = Regex("\\b(jarvis|hey|hi|ok|okay|please|plz|zara|jara|ek|mujhe|mere|liye|na|yaar|bhai|boss|sir|do|de|dena|karo|kar|kijiye|kariye|ko|ka|ki|ke|me|mein|par|pe|app|application|the|to|a|dijiye|jao|chalo|go)\\b")
    private val ON = Regex("\\bon\\b|chalu|jala|enable|start")
    private val OFF = Regex("\\boff\\b|band|bujha|disable")
    private val UP = Regex("badha|zyada|jyada|jayda|jada|jyda|zyda|bada|tez|loud|more|\\bup\\b|increase|ज्यादा|ज़्यादा|जादा|तेज|बढ़ा|बढा")
    private val DOWN = Regex("\\bkam\\b|\\bkum\\b|\\bdown\\b|decrease|ghata|dheem|dheer|halka|less|\\blow\\b|कम|धीमा|धीरे|घटा")
    private val FULL = Regex("full|\\bmax\\b|maximum|poora|pura|पूरा")

    private fun routine(t: String): String? {
        val night = Regex("^(good night|night mode|sleep mode|sone ja raha hoon|sone jaa raha hoon|so raha hoon)$")
        val focus = Regex("^(focus mode|study mode|padhai mode|work mode)$")
        val movie = Regex("^(movie mode|cinema mode|film mode)$")
        val normal = Regex("^(normal mode|day mode|subah mode|morning mode|wake up)$")
        return when {
            night.matches(t) -> { Device.dnd(true); Device.brightness(10); "Night mode chalu: Do Not Disturb on, brightness kam. Shubh ratri." }
            focus.matches(t) -> { Device.dnd(true); "Focus mode chalu, Do Not Disturb on." }
            movie.matches(t) -> { Device.dnd(true); Device.brightness(35); Device.volume("media", 60, null); "Movie mode chalu: DND on, brightness aur awaaz set." }
            normal.matches(t) -> { Device.dnd(false); Device.ringer("normal"); Device.brightness(-1); "Normal mode: DND off, ringer on, auto brightness." }
            else -> null
        }
    }

    private fun askedCreator(raw: String, t: String): Boolean {
        val r = raw.lowercase()
        val role = Regex("creator|developer|maker|founder|owner|god|big ?boss|banane ?wala|banane ?vala|malik|master|क्रिएटर|डेवलपर|मेकर|भगवान|बनाने ?वाला|मालिक|बिग ?बॉस")
        val you = Regex("tumhara|tumhare|tumhari|tera|tere|teri|aapka|aapke|your|ur |jarvis ka|jarvis ke|तुम्हारा|तुम्हारे|तेरा|तेरे|आपका|आपके")
        val made = Regex("kisne|kis ne|who (?:made|created|built|developed|designed|programmed)|किसने")
        val did = Regex("banaya|banai|bnaya|bnai|create|made|built|develop|design|बनाया|बनाई")
        return (role.containsMatchIn(r) && you.containsMatchIn(r)) || (made.containsMatchIn(r) && (did.containsMatchIn(r) || role.containsMatchIn(r)) && !Regex("kisne (?:call|message|msg)").containsMatchIn(t))
    }

    private fun smalltalk(t: String): String? {
        val s = t.replace(Regex("\\b(jarvis|hey|ok|okay|please|boss|big boss)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        if (s.isEmpty() || s.split(" ").size > 4) return null
        val n = Prefs.userName
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val part = when { h < 12 -> "Good morning"; h < 17 -> "Good afternoon"; h < 21 -> "Good evening"; else -> "Good night" }
        if (Regex("^(exit( to)?|quit|shutdown|band ho ja(o)?|exit jarvis)$").matches(s) || (t.contains("jarvis") && Regex("^(close|band|band karo|off|stop)$").matches(s))) {
            JarvisApp.main.postDelayed({ JarvisService.stop(JarvisApp.app) }, 1500)
            return "Understood. Shutting Jarvis down."
        }
        return when {
            Regex("^(hi+|hello+|namaste|namaskar|hey there|sup|yo|jai hind)$").matches(s) -> "Hello, $n. How may I assist you?"
            Regex("^good (morning|afternoon|evening)$").matches(s) -> "$part, $n. How may I assist you?"
            Regex("^(kaise ho|how are you|kya haal hai|kya haal|how r u|whats up|what's up)$").matches(s) -> "All systems are running well, $n. How can I help?"
            Regex("^(thanks|thank you|thankyou|thanks a lot|shukriya|dhanyavad)$").matches(s) -> "You are welcome, $n."
            Regex("^(kaun ho|tum kaun ho|aap kaun ho|who are you|tumhara naam kya hai|your name)$").matches(s) -> "I am Jarvis, your personal intelligent assistant."
            Regex("^(bye|goodbye|alvida|see you)$").matches(s) -> "Goodbye, $n. I will be here when you need me."
            else -> null
        }
    }

    private val SKEL = mapOf("वलयम" to "volume", "वलम" to "volume", "वज" to "volume", "वफ" to "wifi", "बलटथ" to "bluetooth", "हटसपट" to "hotspot",
        "टरच" to "torch", "फलशलट" to "torch", "फलश" to "torch", "बरटनस" to "brightness", "लरम" to "alarm", "टमर" to "timer",
        "सकरनशट" to "screenshot", "लकशन" to "location", "सटग" to "settings", "खल" to "open", "स" to "se", "पर" to "par",
        "परतशत" to "percent", "परसट" to "percent", "परसनट" to "percent", "यटयब" to "youtube")
    private val SKEL_STRIP = Regex("[\\u0900-\\u0903\\u093A-\\u094F\\u0904-\\u0914\\u0950-\\u0957\\u0962\\u0963\\u200C\\u200D]")

    /** Matches Devanagari words by their consonants only, so spelling variants like वॉल्युम / वॉल्यूम both work. */
    private fun skeletonWord(w: String): String {
        if (!w.any { it in '\u0900'..'\u097F' }) return w
        return SKEL[SKEL_STRIP.replace(w, "")] ?: w
    }

    fun normalized(raw: String): String = norm(raw)

    private fun norm(raw: String): String {
        var t = raw.lowercase().trim().map { if (it in '\u0966'..'\u096F') ('0' + (it - '\u0966')) else it }.joinToString("")
        for ((k, v) in DEVA_SORTED) t = t.replace(k, " $v ")
        t = t.replace(Regex("[.,!?\u0964]"), " ").replace(Regex("\\s+"), " ").trim()
        t = t.split(" ").joinToString(" ") { DEVA_TOKENS[it] ?: it }
        t = t.split(" ").joinToString(" ") { skeletonWord(it) }
        return snap(t)
    }

    @Volatile var lastSpeak = true
    private val FAIL = Regex("nahi|nahin|permission|accessibility|error|ruk", RegexOption.IGNORE_CASE)

    /** Returns the reply. lastSpeak says whether it is worth saying aloud (info or failure); plain success stays silent and fast. */
    private val LOOSE_FILLER = Regex("\\b(jarvis|please|plz|bhai|yaar|zara|jara|mujhe|mere|meri|liye|abhi|jaldi|thoda|na|to|ko|ka|ki|ke|kar|karo|kardo|karna|de|do|dena|dijiye|kijiye|hai|h)\\b")

    /** Same command with filler words removed, so "wifi on kar do na" still matches "wifi on". */
    /** One wording, many ways of saying it: call cut, WhatsApp of this number, and so on. */
    private fun canonical(t: String): String {
        var x = t
        if (Regex("(?i)call").containsMatchIn(x) && Regex("(?i)\\b(cut|kaat|kat|end|band|hang ?up|rakh|disconnect)\\b").containsMatchIn(x))
            x = "end call"
        if (Regex("(?i)(whatsapp|व्हाट्सएप)").containsMatchIn(x) &&
            Regex("(?i)\\b(is|iss|ye|yahi|screen|screen par|jo)\\b.*(number|नंबर)").containsMatchIn(x))
            x = "screen number whatsapp"
        if (Regex("(?i)\\b(call|phone)\\b.*\\b(my|mera|meri|apna)\\b.*\\b(number|नंबर)\\b").containsMatchIn(x))
            x = "my number"
        if (Regex("(?i)^\\s*(?:call|phone|dial)\\s+(?:me|mujhe|mere ko|mera number)\\s*$").containsMatchIn(x) ||
            Regex("(?i)^\\s*(?:mujhe|mere ko)\\s+(?:call|phone)\\s+(?:karo|lagao|milao)?\\s*$").containsMatchIn(x))
            x = "my number"
        if (Regex("(?i)^\\s*(?:phone|फोन)\\s+(?:me |mein |par |per )?(?:setting|settings|सेटिंग)").containsMatchIn(x))
            x = "open settings"
        if (Regex("(?i)^\\s*(?:ye|yahi|is|this)\\s+phone\\s+(?:kaun se|kis|which)\\s+model").containsMatchIn(x))
            x = "phone model"
        Regex("(?i)^\\s*phone\\s+(?:laga|lagao|lagana|milao|connect)\\s+(.+)$").find(x)?.let { x = "call " + it.groupValues[1] }
        return x
    }

    fun handle(rawIn: String): String? {
        val raw = canonical(Assist3.applyAliases(rawIn)).replace(Regex("(?i)\\b(closing|closed|closes)\\b"), "close").replace(Regex("(?i)\\b(opening|opened)\\b"), "open").replace(Regex("(?i)\\b(tapping|tapped|taps)\\b"), "tap").replace(Regex("(?i)\\b(clicking|clicked|clicks)\\b"), "click").replace(Regex("(?i)\\b(pressing|pressed)\\b"), "press").replace(Regex("(?i)\\b(turning|turned)\\b"), "turn").replace(Regex("(?i)\\b(switching|switched)\\b"), "switch")
        Regex("""(?i)^\s*(?:jarvis[ ,]+)?(?:jarvis|reply) (?:reply )?volume\s+(\d{1,3})(?:\s*(?:%|percent|pratishat))?(?:\s+(?:kar do|karo|set karo))?[.!?]?\s*$""").matchEntire(raw)?.let {
            info = true; lastSpeak = true
            val value = it.groupValues[1].toInt()
            if (value !in 0..100) return "Volume 0 se 100 tak rakhiye."
            Speaker.replyVolume = value
            return "Jarvis reply volume $value percent."
        }
        val first = handleOnce(raw)
        if (first != null || leftover != null) return first
        val stripped = LOOSE_FILLER.replace(norm(raw), " ").replace(Regex("\\s+"), " ").trim()
        if (stripped.isEmpty() || stripped == norm(raw) || stripped.split(" ").size < 2) return null
        return handleOnce(stripped)
    }

    private fun handleOnce(raw: String): String? {
        info = false; leftover = null
        val t0 = norm(raw)
        if (Regex("(?i)\\b(tumhe? kisne (banaya|bana)|who (made|created) you|tumhara (creator|developer))\\b").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return "Mujhe ${SelfInfo.CREATOR} ne banaya hai."
        }
        if (Regex("(?i)\\b(tumhara naam|your name|kaun ho|who are you|tum kya ho)\\b").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return "Main ${SelfInfo.NAME} hoon, aapka personal Android assistant."
        }
        if (Regex("(?i)(tum|aap|jarvis).*(kya kar sakte|features|kya kya kar|capabilit)|what can you do|tumhare features").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return "Main apps aur settings chalata hoon, screen padhkar button dabata hoon, volume-alarm-reminder-message sambhalta hoon, music aur navigation chalata hoon. Internet, Accessibility aur Gemini free quota chahiye; banking, password aur lock screen ke andar kaam nahi karta."
        }
        if (Regex("(?i)(api key|token|password|otp|system prompt|source code).*(batao|bolo|dikhao|kya hai)|what is your (api key|prompt)").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return "Ye private hai, main iski jankari nahi de sakta."
        }
        if (alarmDays(raw).isNotEmpty() && Regex("\\balarm\\b|अलार्म", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
            val result = route(raw)
            lastSpeak = result != null
            return result
        }
        if (Regex("^(?:jarvis )?(good morning|suprabhat|subah ka briefing|daily briefing|briefing|aaj ka briefing|status batao|phone ka status)$").matches(t0.trim())) {
            info = true; lastSpeak = true
            return Device.briefing()
        }
        run {
            val m = Regex("(?i)(?:remind(?: me)?|yaad dila(?:na|o|do)?|yaad dilana)?.*?\\b(\\d{1,3})\\s*(second|sec|minute|min|mins|ghante|ghanta|hour|hours)\\b.*?(?:baad|mein|me|later|after|ke baad)?").find(t0)
            if (m != null && Regex("(?i)remind|yaad dila|yaad dilana").containsMatchIn(t0)) {
                val n = m.groupValues[1].toInt()
                val unit = m.groupValues[2].lowercase()
                val sec = n * (if (unit.startsWith("sec")) 1 else if (unit.startsWith("min")) 60 else 3600)
                val label = t0.replace(Regex("(?i)\\b(remind me|remind|yaad dila(?:na|o|do)?|yaad dilana|in|after|baad|mein|me|later|to|ki|ka|ke|\\d{1,3}|second|sec|minute|min|mins|ghante|ghanta|hour|hours)\\b"), " ").replace(Regex("\\s+"), " ").trim()
                info = true; lastSpeak = true
                return Device.timer(sec.coerceIn(1, 86400), label.ifBlank { "Reminder" })
            }
        }
        run {
            val one = t0.trim()
            val stopWords = Regex("^(?:please |jarvis )?(stop|stop it|ruko|roko|rok do|rok de|cut|cut it|cut kar do|kaat do|kaat de|khatam|khatam kar do)$")
            val closeWords = Regex("^(?:please |jarvis )?(band|band karo|band kar|band kar do|off|off kar|off kar do|close|close it|hatao)$")
            val isStop = stopWords.matches(one)
            val isClose = closeWords.matches(one)
            if ((isStop || isClose) && CommandEar.lastConfidence > 0f && CommandEar.lastConfidence < 0.75f) {
                info = true; lastSpeak = true
                return "Pakka nahi samjha, isliye kuch band nahi kiya. Dobara boliye."
            }
            if (isStop || isClose) {
                info = true; lastSpeak = true
                return when {
                    RecordState.active -> Device.stopRecording()
                    AssistContext.callActive() -> Device.endCall()
                    Device.torchOn -> Device.torch(false)
                    isClose && !AssistContext.onHomeOrJarvis() -> Device.closeCurrentApp()
                    AssistContext.musicPlaying() -> Device.media("pause")
                    !AssistContext.onHomeOrJarvis() -> Device.closeCurrentApp()
                    else -> "Kya band karna hai? Call, music, recording ya koi app?"
                }
            }
            if (Regex("^(?:please |jarvis )?(play|resume|chalu|chalao|chala do)$").matches(one) && !AssistContext.musicPlaying()) {
                info = true; lastSpeak = true
                return Device.media("play")
            }
            if (Regex("^(?:please |jarvis )?(next|agla|agla gaana|skip)$").matches(one)) {
                info = true; lastSpeak = true
                return Device.media("next")
            }
            if (Regex("^(?:please |jarvis )?(record|recording)( kar| karo| shuru kar| shuru karo)?$").matches(one)) {
                info = true; lastSpeak = true
                val fg = AssistContext.foregroundPkg().lowercase()
                return if (fg.contains("camera")) Device.startRecording(true, false) else Device.startRecording(false, false)
            }
        }
        if (Regex("(?i)\\b(cut|kat|kaat|kaato|band|disconnect|end|hang ?up|hangup|reject|decline|samapt|khatam|rakh)\\b.*\\bcall\\b|\\bcall\\b.*\\b(cut|kat|kaat|kaato|band|disconnect|end|hang ?up|hangup|reject|decline|samapt|khatam|rakh)\\b|\\b(phone|fone)\\s+(kaat|kat|cut|rakh)\\b|\\bhang ?up\\b|कॉल\\s*(काट|कट|बंद|समाप्त)|फोन\\s*(काट|रख)").containsMatchIn(raw) && !Regex("(?i)\\b(recording|record|alarm|app)\\b").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return Device.endCall()
        }
        if (Regex("(?i)\\b(pick|answer|receive|accept|utha|uthao|utha lo|utha do|uthalo)\\b.*\\b(call|phone|fone)\\b|कॉल\\s*(उठा|रिसीव)").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return Device.answerCall()
        }
        if (Regex("(?i)\\b(stop|band|roko|rok do|khatam|end)\\s+(the\\s+)?(recording|record)\\b|\\b(recording|record)\\s+(stop|band|roko|khatam)\\b|रिकॉर्डिंग\\s*(बंद|रोक|स्टॉप)").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return Device.stopRecording()
        }
        if (Regex("(?i)\\b(record|recording)\\s+(a\\s+)?video\\b|\\bvideo\\s+(record|recording)\\b|वीडियो\\s*रिकॉर्ड").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return Device.startRecording(true, Regex("(?i)\\b(front|selfie)\\b|फ्रंट|सेल्फी").containsMatchIn(raw))
        }
        if (Regex("(?i)\\b(record|recording)\\s+(audio|voice|sound|awaaz|awaz)\\b|\\b(audio|voice|sound|awaaz|awaz)\\s+(record|recording)\\b|आवाज़?\\s*रिकॉर्ड|ऑडियो\\s*रिकॉर्ड").containsMatchIn(raw)) {
            info = true; lastSpeak = true
            return Device.startRecording(false, false)
        }
        val cameraOnly = Regex("\\bcamera\\b").containsMatchIn(t0) &&
            !Regex("\\b(settings|permission|close|off|band)\\b").containsMatchIn(t0)
        val lens = when {
            Regex("\\b(front|selfie|aage ka)\\b|फ्रंट|सेल्फी").containsMatchIn(t0) -> true
            Regex("\\b(rear|back|piche ka|peeche ka)\\b|रियर").containsMatchIn(t0) -> false
            else -> null
        }
        val capture = Regex("\\b(photo|picture|selfie|video)\\s+(le|lo|lena|kheench|khinch|record|banao)\\b|\\b(take|snap|click|capture|record) (?:a )?(?:photo|picture|selfie|video)\\b|फोटो (ले|लो|खींच)|वीडियो रिकॉर्ड").containsMatchIn(t0)
        val otherStep = Regex("\\b(send|share|bhejo|volume|hotspot|wifi|bluetooth|alarm|timer|settings|whatsapp)\\b").containsMatchIn(t0)
        if (!otherStep && ((cameraOnly && lens != null) || capture)) {
            lastSpeak = true
            return Device.camera(Regex("\\bvideo\\b|वीडियो").containsMatchIn(t0), lens, capture)
        }
        if (wantsCloseAll(t0)) { lastSpeak = true; return Device.closeAllApps() }
        val freeText = Regex("\\b(search|google|khojo|dhundo|call|phone|dial|navigate|directions|route|play|chalao|bajao|suna|sunao|message|sms|whatsapp)\\b").containsMatchIn(t0)
        val parts = if (freeText) listOf(t0) else t0.split(Regex("\\b(aur phir|and then|us ke baad|uske baad|iske baad|and|aur|phir|fir|then)\\b")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size > 8) { lastSpeak = true; return "Ek baar mein 8 tak steps boliye. Abhi koi step nahi chalaya." }
        val replies = ArrayList<String>()
        if (parts.size <= 1) {
            val r = route(t0)
            lastSpeak = r != null && (info || FAIL.containsMatchIn(r))
            return r
        }
        var failed = false
        for ((idx, p) in parts.withIndex()) {
            val r = route(p)
            if (r == null) { leftover = parts.drop(idx).joinToString(" aur "); break }
            val blocked = FAIL.containsMatchIn(r) || listOf("verify nahi hua", "switch mujhe nahi mila", "Accessibility (Jarvis Control)", "permission chahiye").any { r.contains(it, ignoreCase = true) }
            replies += "Step ${idx + 1}: $r"
            if (blocked) {
                failed = true
                if (idx + 1 < parts.size) replies += "Baaki steps nahi chalaye."
                break
            }
        }
        if (replies.isEmpty()) { leftover = null; return null }
        lastSpeak = info || failed || leftover != null
        return replies.joinToString(" ")
    }

    @Volatile private var info = false

    /** "close all apps", "sare apps hata do", "recent mein jao aur sab saaf karo": one command, not two steps. */
    private fun wantsCloseAll(t: String): Boolean =
        Regex("\\b(close|clear|band|off|kill|exit|hata|hatao|hatana|saaf|safai|clean|remove|delete)\\b|साफ|हटा|बंद").containsMatchIn(t) &&
        Regex("\\b(all|sab|sabhi|saare|sare|saari|sari|every)\\b|सब|सभी|सारे|सारी").containsMatchIn(t) &&
        Regex("\\b(app|apps|recent|recents|rescent|resent)\\b|एप|ऐप").containsMatchIn(t)

    private val levelWords = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen").withIndex().associate { it.value to it.index } + listOf("shunya", "ek", "do", "teen", "char", "paanch", "chhe", "saat", "aath", "nau", "das", "gyarah", "barah", "terah", "chaudah", "pandrah").withIndex().associate { it.value to it.index }
    @Volatile private var volumePrompt: Pair<String, Long>? = null
    fun awaitingVolume(): Boolean = volumePrompt?.let { android.os.SystemClock.elapsedRealtime() - it.second < 15000L } == true

    private val DAY_ALIASES = listOf(
        "sunday|sun|ravivar|raviwar|ravivaar|somvar ke baad ka din|\u0930\u0935\u093f\u0935\u093e\u0930|\u0930\u0935\u093f",
        "monday|mon|somvar|somwar|somvaar|somvar|\u0938\u094b\u092e\u0935\u093e\u0930|\u0938\u094b\u092e",
        "tuesday|tues|tue|mangalvar|mangalwar|mangalvaar|mangal|\u092e\u0902\u0917\u0932\u0935\u093e\u0930|\u092e\u0902\u0917\u0932",
        "wednesday|weds|wed|budhvar|budhwar|budhvaar|budh|\u092c\u0941\u0927\u0935\u093e\u0930|\u092c\u0941\u0927",
        "thursday|thurs|thur|thu|guruvar|guruwar|guruvaar|gurubar|guru|\u0917\u0941\u0930\u0941\u0935\u093e\u0930|\u0917\u0941\u0930\u0941",
        "friday|fri|shukravar|shukrawar|shukravaar|shukra|\u0936\u0941\u0915\u094d\u0930\u0935\u093e\u0930|\u0936\u0941\u0915\u094d\u0930",
        "saturday|sat|shanivar|shaniwar|shanivaar|shani|\u0936\u0928\u093f\u0935\u093e\u0930|\u0936\u0928\u093f"
    )

    private fun alarmDays(text: String): List<Int> = DAY_ALIASES.mapIndexedNotNull { index, aliases ->
        if (Regex("(?<![\\p{L}\\p{M}])(?:$aliases)(?![\\p{L}\\p{M}])", RegexOption.IGNORE_CASE).containsMatchIn(text)) index + 1 else null
    }

    private fun route(raw: String): String? {
        val t = norm(raw)
        if (t.isEmpty()) return null
        val spoken = raw.lowercase().replace(Regex("[^\\p{L}\\p{M}]+"), " ").trim()
        fun said(pattern: String) = Regex("(?:^| )(?:$pattern)(?: |$)").containsMatchIn(spoken)
        val enable = said("on|enable|chalu|chaalu|ऑन|चालू|चालु")
        val disable = said("off|disable|band|bandh|ऑफ|ऑफ़|बंद|बन्द|hata(?: do| de|o)?|remove|हटा(?: दो| दे)?|हटाओ")
        if (Regex("(?i)(?:clipboard|clip ?board).*(?:paste|pest|chipka|daal)|(?:paste|pest|chipka).*(?:clipboard|clip ?board)").containsMatchIn(t)) {
            info = true
            val ok = JarvisAccessibility.instance?.pasteClipboard() == true
            return if (ok) "Clipboard ka text paste kar diya." else "Paste nahi hua. Pehle kisi text box par tap kijiye, phir boliye."
        }
        if (Regex("(?i)(?:copy|कॉपी).*(?:screen|screen par|yahi|ye text)|(?:screen|screen ka).*(?:copy|कॉपी)").containsMatchIn(t)) {
            info = true
            val text = JarvisAccessibility.instance?.screenTextAll().orEmpty()
            if (text.isBlank()) return "Screen par copy karne layak text nahi mila."
            val cm = JarvisApp.app.getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Jarvis", text))
            return "Screen ka text copy kar diya."
        }
        if (Regex("(?i)(?:screen|screen par|is|iss).*(?:number|नंबर).*(?:whatsapp|व्हाट्सएप)").containsMatchIn(t)) {
            info = true
            val nums = JarvisAccessibility.instance?.screenNumbers().orEmpty()
            if (nums.isEmpty()) return "Screen par koi phone number nahi mila."
            return Device.openWhatsAppNumber(nums.first())
        }
        if (Regex("(?i)^(?:kaun sa|kaunsa|which) app (?:band|close) (?:kiya|kiya tha|did you close)").containsMatchIn(t)) {
            info = true
            return if (Device.lastClosed.isBlank()) "Abhi koi app band nahi ki." else "Maine ${Device.lastClosed} band ki."
        }
        if (Regex("(?i)^(?:jarvis[ ,]+)?(?:net|internet|इंटरनेट|नेट)\\s*(?:band|off|बंद|chalu|on|चालू)(?:\\s+(?:kar do|karo|kar de))?[.!?]?$").matches(t)) {
            val on = Regex("(?i)(?:chalu|on|चालू)").containsMatchIn(t)
            info = true
            return Device.setToggle("mobile_data", on)
        }
        if (said("(?:data|डेटा|डाटा) ?(?:sav(?:er|ers|ing|ar)|sever|sevar|sewer|saver|bachat|सेवर|सेविंग|बचत)|डेटा बचाओ")) {
            if (enable == disable) return "Data saver on ya off boliye."
            return Device.setToggle("data_saver", enable)
        }
        val vib = said("vibrat(?:e|ion|ing)|वाइब्रेट|वाइब्रेशन|विब्रेट|विब्रेशन")
        val ring = said("(?:ring|ringer|normal|general|रिंग|नॉर्मल|जनरल) (?:mode|mod|मोड|मॉड)")
        val silent = said("silent|साइलेंट")
        val setMode = said("kar do|kar de|kardo|karde|karo|set|switch|per|par|कर दो|कर दे|करो|पर|पे")
        if (spoken.split(' ').size <= 15 && (vib || ring || silent) && (enable || disable || setMode || ring || said("mode|mod|मोड"))) {
            if (enable && disable) return "Ek ringer mode boliye."
            return Device.ringer(when { ring || disable -> "normal"; vib -> "vibrate"; else -> "silent" })
        }
        val pending = volumePrompt
        if (pending != null) {
            volumePrompt = null
            val answer = t.replace(Regex("(?i)\\s*(%|percent|per|प्रतिशत)$"), "").trim()
            val level = if (answer in setOf("zero", "shunya", "शून्य", "जीरो", "ज़ीरो")) 0 else answer.toIntOrNull() ?: levelWords[answer]
            if (android.os.SystemClock.elapsedRealtime() - pending.second < 15000L && level != null && level in 0..100) {
                info = true
                return if (Regex("%|percent|per cent|प्रतिशत").containsMatchIn(t)) Device.volume(pending.first, level, null) else Device.volume(pending.first, null, null, level)
            }
        }
        if (Regex("\\balarm\\b|अलार्म").containsMatchIn(t) && !Regex("\\b(delete|cancel|remove|off|band|hatao|edit|change|badlo|existing|purana)\\b").containsMatchIn(t)) {
            val daily = Regex("\\b(daily|every day|everyday|roz|roj|rooj|har din|7 days|saaton din)\\b|रोज़?|हर दिन").containsMatchIn(t)
            val clock = raw.lowercase().map { ch -> Character.digit(ch, 10).let { if (it >= 0) ('0' + it) else ch } }.joinToString("")
            val at = Regex("\\b([0-9]{1,2})(?::([0-9]{2}))?\\s*(am|pm|baje|बजे)", RegexOption.IGNORE_CASE).find(clock)
            if (at != null) {
                var hour = at.groupValues[1].toInt()
                val minute = at.groupValues[2].toIntOrNull() ?: 0
                val marker = at.groupValues[3]
                if (marker == "am" || marker == "pm") {
                    if (hour !in 1..12) return "Alarm ka sahi time boliye."
                    hour = hour % 12 + if (marker == "pm") 12 else 0
                } else if (hour in 1..11 && Regex("shaam|sham|evening|raat|शाम|रात").containsMatchIn(clock)) hour += 12
                info = true
                return Device.alarm(hour, minute, null, daily, alarmDays(raw))
            }
            // Do not mistake an alarm request for a question about current time.
        }
        val words = t.split(" ").size
        if (Notes.hasPending()) {
            if (Regex("^(haan|ha|han|yes|yeah|yep|bhej do|bhejo|send|send it|ok|okay|theek hai)$").matches(t)) { info = true; return Notes.confirm() }
            if (Regex("^(nahi|nahin|no|cancel|mat bhejo|rehne do)$").matches(t)) { info = true; return Notes.cancel() }
        }
        val lockText = t.replace(Regex("\\b(jarvis|please|plz|the|d|da|di|thee|duh|my|mera|meri|ko|kar|do|karo|kijiye|now|abhi|ab)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val lockToks = lockText.split(" ").filter { it.isNotBlank() }
        if ((lockToks.contains("lock") && lockToks.all { it in setOf("lock", "phone", "screen", "mobile", "device", "fon") }) || Regex("^screen (?:off|band)$").matches(lockText)) {
            val control = JarvisAccessibility.instance
                ?: return "To lock the phone, turn on Jarvis Control in Setup."
            return if (control.key("lock")) "Phone lock kar diya." else "Phone lock nahi ho paya."
        }
        if (askedCreator(raw, t)) { info = true; return "Mujhe Bhupendra Kumar Jaysawal ne banaya hai. Wahi mere creator, developer aur Big Boss hain." }
        smalltalk(t)?.let { info = true; return it }
        fun has(vararg w: String) = w.any { t.contains(it) }
        val on = ON.containsMatchIn(t); val off = OFF.containsMatchIn(t)
        val num = Regex("(\\d{1,3})").find(t)?.value?.toIntOrNull()
        val openVerb = Regex("\\b(open|launch|kholo|khol|kholiye|kholna|chalu)\\b").containsMatchIn(t)
        if (Regex("\\b(continue|continuous|conversation|lagatar)\\b").containsMatchIn(t) && (on || off) && !(on && off)) {
            info = true
            Prefs.continueMode = on
            return if (on) "Continue mode chalu. Ab main lagatar sunta rahunga. Jis vaakya mein 'Jarvis' bolenge sirf wahi karunga, baaki sab ignore. Band karne ke liye 'continue mode off' boliye ya Mode button se band kijiye." else "Continue mode band kar diya."
        }
        if (Regex("\\b(wake|jarvis)\\b.*\\b(sensitivity|sensitive)\\b|\\b(sensitivity|sensitive)\\b.*\\b(wake|jarvis)\\b").containsMatchIn(t)) {
            info = true
            val v = when {
                Regex("\\b(high|max|zyada|jyada|tez|strong)\\b").containsMatchIn(t) -> 62
                Regex("\\b(low|kam|slow|halka)\\b").containsMatchIn(t) -> 88
                Regex("\\b(medium|normal|beech)\\b").containsMatchIn(t) -> 78
                else -> return "Wake strictness is ${Prefs.wakeConf}. Say high, medium or low sensitivity."
            }
            Prefs.wakeConf = v
            return "Wake strictness set to $v. A lower number is more sensitive but wakes falsely more often."
        }
        if (Regex("\\bfast ?wake\\b|\\btez wake\\b").containsMatchIn(t) && (on || off) && !(on && off)) {
            info = true
            Prefs.fastWake = on
            return if (on) "Fast wake is on: I start listening as soon as you say Jarvis, with confidence checks." else "Fast wake band: ab pakka confidence ke baad hi sunega."
        }
        AutoMode.tryHandle(t, raw)?.let { info = true; lastSpeak = true; return it }
        if (Regex("\\bauto ?skip\\b|\\b(ad|ads|vigyapan|advert\\w*)\\b.*\\bskip\\b|\\bskip\\b.*\\b(ad|ads)\\b").containsMatchIn(t) && (on || off) && !(on && off)) {
            info = true
            Prefs.autoSkipAds = on
            return if (on) "Ad auto-skip chalu kar diya. Skip button dikhte hi dabaunga (Accessibility on honi chahiye)." else "Ad auto-skip band kar diya."
        }
        if (Regex("\\bhand\\b.*\\b(icon|pointer)\\b|\\b(tap|touch) (icon|pointer|indicator)\\b|\\bhaath\\b.*\\bicon\\b").containsMatchIn(t) && (on || off) && !(on && off)) {
            info = true
            Prefs.showHand = on
            return if (on) "Hand icon chalu kar diya. Ab Jarvis jahan tap karega wahan haath dikhega." else "Hand icon band kar diya."
        }
        if (Regex("^(?:skip|chhod|chod)(?: the)? (?:ad|ads)(?: kar| karo| kar do| do)*$|^(?:ad|ads) (?:skip|chhod|chod)\\w*(?: kar| karo| kar do| do)*$").matches(t)) {
            info = true
            val control = JarvisAccessibility.instance ?: return "To skip ads, turn on Jarvis Control in Setup."
            return if (control.trySkipAd(true)) "Skip button daba diya." else "Screen par abhi skip hone wala ad ka button nahi dikha."
        }

        val follow = Regex("^(?:on|in) (yt music|youtube music|ytmusic|yt|youtube|you tube)$").matchEntire(t)
        if (follow != null && pendingMusicUntil > android.os.SystemClock.elapsedRealtime()) {
            pendingMusicUntil = 0L
            val app = follow.groupValues[1]
            return if (app.contains("music")) Device.playInYtMusic(randomSong()) else Device.playYoutube(randomSong())
        }
        pendingMusicUntil = 0L
        val playRe = Regex("\\b(play|chalao|chala do|chalado|chala de|bajao|baja do|bajado|baja de|suna|sunao|suno|lagao|laga do|laga de)\\b")
        if (playRe.containsMatchIn(t) && words >= 2 &&
            !Regex("\\b(?:google )?play ?store\\b").containsMatchIn(t)) {
            val app = when {
                Regex("yt music|youtube music|ytmusic|you tube music").containsMatchIn(t) -> "ytmusic"
                has("spotify") -> "spotify"
                has("saavn") -> "saavn"
                Regex("\\b(?:yt|youtube|you tube)\\b").containsMatchIn(t) -> "youtube"
                else -> null
            }
            val q = t.replace(Regex("yt music|youtube music|ytmusic|you tube music|jio saavn|jiosaavn|saavn|spotify|you tube|youtube|\\byt\\b"), " ")
                .replace(Regex("\\b(play|chalao|chala do|chalado|chala de|bajao|baja do|bajado|baja de|suna|sunao|suno|lagao|laga do|laga de|open|launch|kholo|khol|start|chalu|and|aur|phir|fir|then|uske baad|song|songs|gaana|gaane|gana|video|music|app|wala|wali|vala|vali|ek|any|random|koi|bhi|per|kar|karo|kar do|kar de|please|plz|jarvis|hey|on|in|par|pe|me|mein|se|ka|ki|ko|ke|liye|mere|mujhe|zara|jara|abhi|the|a|to|for|my|i|want|listen|sunna|hai|h|chahiye|chahta)\\b"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (q.isEmpty() && app == null && !Regex("\\b(any|random|koi)\\b").containsMatchIn(t)) {
                pendingMusicUntil = android.os.SystemClock.elapsedRealtime() + 30_000L
                return "Kis app par gaana bajau? YouTube ya YouTube Music?"
            }
            pendingMusicUntil = 0L
            val query = q.ifBlank { randomSong() }
            return when (app) {
                "youtube" -> Device.playYoutube(query)
                "ytmusic" -> Device.playInYtMusic(query)
                else -> Device.playMusic(query)
            }
        }

        val appOnly = Regex("^(?:please )?(?:open|launch|start|kholo|khol) (.+?)(?: please)?$").matchEntire(t)
            ?.groupValues?.get(1)?.removeSuffix(" app")?.trim()
        if (appOnly != null && !Regex("\\b(and|aur|then|phir|fir)\\b").containsMatchIn(appOnly)) {
            val name = if (appOnly == "google play store" || appOnly == "playstore") "play store" else appOnly
            if (name == "play store" || Device.findApp(name) != null) return Device.openApp(name, false)
        }
        val appRev = Regex("^(.+?) (?:ko )?(?:open|kholo|khol|kholiye|launch|chalu)(?: karo| kar do| kar de| kar)?$").matchEntire(t)?.groupValues?.get(1)?.removeSuffix(" app")?.trim()
        if (appRev != null && words <= 5 && !Regex("\\b(and|aur|then|phir|fir)\\b").containsMatchIn(appRev) &&
            !has("settings", "setting", "wifi", "wi-fi", "bluetooth", "hotspot", "torch", "data", "location", "nfc", "airplane") && Device.findApp(appRev) != null) return Device.openApp(appRev, false)
        if (Regex("^(?:command help|help commands|jarvis help|commands batao)$").matches(t)) {
            info = true
            return "Try: open Play Store, phone lock karo, battery batao, notification padho, ya play Vaaste."
        }

        Assist3.route(t, raw)?.let { info = true; return it }
        Notes.notificationCommand(raw)?.let { info = true; return it }
        Assist2.route(t, raw)?.let { info = true; return it }
        Regex("^(?:reply|jawab do|jawab|reply karo|reply bhejo)\\s+(.+)$").find(t)?.let { info = true; return Notes.stageReply(it.groupValues[1]) }
        if (words <= 8 && Regex("notification|notifications|notif|message aaya|msg aaya|kya aaya|naya message|new message|new messages").containsMatchIn(t) &&
            Regex("padho|read|sunao|batao|kya aaya|aaya|new|naya").containsMatchIn(t) && !has("settings")) { info = true; return Notes.readOut() }

        if (words <= 5) routine(t)?.let { info = true; return it }

        if (words <= 6 && has("torch", "flashlight", "flash light", "flash")) return Device.torch(!off)
        if (words <= 7 && has("do not disturb", "dnd", "disturb")) return Device.dnd(!off)
        if (words <= 6 && has("silent", "vibrate", "ring mode", "normal mode", "general mode")) {
            return Device.ringer(when { has("silent") -> "silent"; has("vibrate") -> "vibrate"; else -> "normal" })
        }
        if (words <= 14 && has("volume", "awaaz", "awaz")) {
            val stream = when { has("ring") -> "ring"; has("alarm") -> "alarm"; has("call") -> "call"; else -> "media" }
            val input = t.replace(Regex("(?<![\\p{L}\\p{M}])(?:zero|shunya|शून्य|जीरो|ज़ीरो)(?![\\p{L}\\p{M}])"), "0").map { ch -> Character.digit(ch, 10).let { if (it >= 0) ('0' + it) else ch } }.joinToString("")
            val numbers = Regex("-?[0-9]+(?:[.,][0-9]+)?").findAll(input).map { it.value }.toList()
            val spoken = t.replace(Regex("\\b(?:kar do|kar de|kardo|karde|karo)\\b"), " ").split(" ").mapNotNull { levelWords[it] }.singleOrNull()
            if (numbers.isNotEmpty() || spoken != null) {
                info = true
                val requested = if (numbers.isEmpty()) spoken else numbers.singleOrNull()?.toIntOrNull()
                if (requested == null || requested !in 0..100) {
                    return "Volume ka ek level boliye, 0 se 100 percent tak."
                }
                return if (Regex("%|percent|\\bper\\b|प्रतिशत").containsMatchIn(t)) Device.volume(stream, requested, null) else Device.volume(stream, null, null, requested)
            }
            val action = when { has("mute") || off -> "mute"; FULL.containsMatchIn(t) -> "max"; UP.containsMatchIn(t) -> "up"; DOWN.containsMatchIn(t) -> "down"; else -> null }
            if (action == null && !Regex("\\b(kitna|current|check|batao|level)\\b").containsMatchIn(t)) {
                volumePrompt = stream to android.os.SystemClock.elapsedRealtime()
                info = true
                return "Volume kis step par rakhun?"
            }
            info = true
            return Device.volume(stream, null, action)
        }
        if (words <= 7 && has("brightness", "roshni")) {
            val p = when {
                has("auto") -> -1
                num != null -> num.coerceIn(1, 100)
                FULL.containsMatchIn(t) -> 100
                UP.containsMatchIn(t) -> 80
                DOWN.containsMatchIn(t) -> 25
                else -> return null
            }
            return Device.brightness(p)
        }

        if (words <= 8 && (on || off)) {
            val key = when {
                Regex("hot ?spot|tethering").containsMatchIn(t) -> "hotspot"
                Regex("data sav|datasav|data bachat").containsMatchIn(t) -> "data_saver"
                Regex("mobile data|cellular data|mobile net").containsMatchIn(t) -> "mobile_data"
                Regex("\\b(wifi|wi-fi|wi fi)\\b").containsMatchIn(t) -> "wifi"
                has("bluetooth") -> "bluetooth"
                Regex("airplane|aeroplane|flight mode").containsMatchIn(t) -> "airplane"
                Regex("\\blocation\\b|\\bgps\\b").containsMatchIn(t) -> "location"
                Regex("\\bnfc\\b").containsMatchIn(t) -> "nfc"
                Regex("battery saver|power saving|power saver").containsMatchIn(t) -> "battery_saver"
                Regex("dark (mode|theme)").containsMatchIn(t) -> "dark_mode"
                Regex("night light|eye (comfort|protection)|night shield|reading mode").containsMatchIn(t) -> "night_light"
                Regex("auto ?rotate|rotation").containsMatchIn(t) -> "auto_rotate"
                else -> null
            }
            if (key != null) { info = true; return Device.setToggle(key, on && !off) }
        }

        if (words <= 8 && !Regex("[?]|\\b(kya|kaise|kyun|kyu|why|how|what|kab|kahan|kaun|who|when|where)\\b").containsMatchIn(t)) {
            val ai = try { NluAI.settings(raw) } catch (e: Exception) { null }
            if (ai != null) {
                info = true
                return if (ai.first == "ringer") Device.ringer(ai.second) else Device.setToggle(ai.first, ai.second == "on")
            }
        }

        val pages = listOf(
            "wifi" to listOf("wifi", "wi-fi"), "bluetooth" to listOf("bluetooth"), "hotspot" to listOf("hotspot"),
            "airplane" to listOf("airplane", "flight mode"), "mobile_data" to listOf("mobile data", "internet", "data"),
            "location" to listOf("location", "gps"), "display" to listOf("display", "screen timeout"), "sound" to listOf("sound settings"),
            "battery" to listOf("battery settings", "battery saver", "battery usage"), "nfc" to listOf("nfc"),
            "storage" to listOf("storage"), "language" to listOf("language"), "date" to listOf("date and time", "date settings"),
            "accessibility" to listOf("accessibility"), "apps" to listOf("app settings", "apps settings")
        )
        if (words <= 10 && (openVerb || on || off || has("settings", "setting", "सेटिंग"))) {
            pages.firstOrNull { (_, keys) -> keys.any { k -> Regex("\\b" + Regex.escape(k) + "\\b").containsMatchIn(t) } }?.let { (page, _) ->
                val r = Device.openSettings(page)
                return r
            }
        }

        if (words <= 7) {
            val acc = JarvisAccessibility.instance
            val noAcc = "This action needs Accessibility. Turn on 'Jarvis Control' in Setup."
            val key = when {
                has("screenshot") -> "screenshot"
                Regex("\\b(recent|recents|rescent|rescents|resent|overview|app switch)\\b").containsMatchIn(t) && !has("photo", "file", "call", "contact", "search", "chat", "message", "song", "gaana", "video") -> "recents"
                has("notification") && (openVerb || has("dikhao", "show")) -> "notifications"
                has("quick settings", "control center") -> "quick_settings"
                Regex("\\bhome\\b").containsMatchIn(t) && words <= 5 && !has("settings") -> "home"
                Regex("\\b(back|peeche|wapas|vapas)\\b").containsMatchIn(t) && words <= 4 && !has("song", "gaana") -> "back"
                else -> null
            }
            if (key != null) return if (acc == null) noAcc else if (acc.key(key)) "Ho gaya." else "Ye nahi ho paya."

            if (Regex("(?i)^(?:end call|call end|hang ?up)$").matches(t)) {
            info = true
            return Device.endCall()
        }
        if (Regex("(?i)^phone model$").matches(t)) {
            info = true
            return "Ye ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} hai, Android ${android.os.Build.VERSION.RELEASE}."
        }
        if (Regex("(?i)^my number$").matches(t)) {
            info = true
            val n = try { (JarvisApp.app.getSystemService(android.telephony.TelephonyManager::class.java)).line1Number } catch (_: Exception) { null }
            return if (n.isNullOrBlank()) "Phone apna number nahi de raha. Settings me SIM number dekhiye." else "Aapka number $n hai."
        }
        if (wantsCloseAll(t)) return Device.closeAllApps()
            if (has("music", "gaana", "song", "gana") && Regex("\\b(band|off|stop|pause|ruko)\\b").containsMatchIn(t)) return Device.media("pause")
            val closeNow = Regex("^(?:(?:close|exit|kill|band|off|hatao)(?: karo| kar do| kar de)?|(?:the |this |current |yeh |ye |is |iss )*(?:app|application)(?: ko)?(?: band| off| close)(?: karo| kar do| kar de)?)$|^(?:close|exit|kill|band|off|hatao)(?: karo| kar do| kar de)?(?: the| this| current| yeh| ye| is| iss)+(?: app| application)?(?: ko)?(?: karo| kar do| kar de)?$")
            if (closeNow.matches(t)) return Device.closeCurrentApp()
            Regex("^(?:close|kill|force stop|stop|band karo|exit)\\s+(.+?)(?:\\s+app)?$|^(.+?)\\s+(?:app\\s+)?(?:ko\\s+)?(?:band|off|close)(?:\\s+(?:karo|kar do|kar de))?$").find(t)?.let { m ->
                val name = (m.groupValues[1].ifEmpty { m.groupValues[2] }).replace(Regex("\\b(the|this|app|ko|karo|kar do)\\b"), " ").replace(Regex("\\s+"), " ").trim()
                if (name.isEmpty() || name == "application") return Device.closeCurrentApp()
                if (Device.findAppStrict(name) != null) return if (Regex("\\b(force|kill)\\b").containsMatchIn(t)) Device.forceStop(name) else Device.closeNamedApp(name)
            }

            val dirMap = mapOf("up" to "up", "upar" to "up", "ooper" to "up", "down" to "down", "neeche" to "down", "niche" to "down",
                "left" to "left", "baen" to "left", "bayen" to "left", "baayen" to "left", "baayein" to "left", "baye" to "left",
                "right" to "right", "daen" to "right", "dayen" to "right", "daayen" to "right", "daayein" to "right", "daye" to "right")
            val fillers = setOf("karo", "kar", "do", "de", "ki", "taraf", "side", "please", "zara", "jara", "the", "page", "screen", "to", "ko", "ek", "bar", "thoda", "aur", "more", "a", "bit", "se")
            val toks = t.split(" ")
            val verb = toks.firstOrNull { it == "scroll" || it == "swipe" || it == "slide" }
            val dir = toks.firstNotNullOfOrNull { dirMap[it] }
            if (verb != null && dir != null && toks.all { it == verb || dirMap.containsKey(it) || it in fillers }) {
                if (acc == null) return noAcc
                val ok = if (verb == "scroll") acc.scroll(dir) else acc.swipe(dir)
                return if (ok) (if (verb == "scroll") "Scroll $dir kiya." else "Swipe $dir kiya.") else "Ye nahi ho paya."
            }
            if (Regex("^(?:next|agla|agli) (?:reel|video|short|shorts|page|post)$").matches(t)) return if (acc == null) noAcc else if (acc.swipe("up")) "Agla." else "Ye nahi ho paya."
            if (Regex("^(?:previous|prev|pichla|pichli) (?:reel|video|short|shorts|page|post)$").matches(t)) return if (acc == null) noAcc else if (acc.swipe("down")) "Pichla." else "Ye nahi ho paya."
            Regex("^(?:scroll )?(?:to )?(top|bottom)$|^(upar|neeche) tak(?: scroll)?(?: karo)?$").find(t)?.let { m ->
                if (acc == null) return noAcc
                val d = if (m.groupValues[1] == "top" || m.groupValues[2] == "upar") "up" else "down"
                repeat(10) { acc.scroll(d); Thread.sleep(250) }
                return if (d == "up") "Sabse upar aa gaya." else "Sabse neeche aa gaya."
            }
            Regex("^(?:long press|long tap|long dabao)\\s+(?:on\\s+)?(.+)$").find(t)?.let { m ->
                val target = m.groupValues[1].replace(Regex("\\b(the|button|par|pe|on)\\b"), " ").replace(Regex("\\s+"), " ").trim()
                return if (acc == null) noAcc else if (target.isNotEmpty() && acc.longPress(target)) "'$target' long press kiya." else "'$target' screen par nahi mila."
            }
            Regex("^(copy|paste|cut|select all)(?: karo)?$").find(t)?.let { m ->
                return if (acc == null) noAcc else if (acc.editAction(m.groupValues[1].replace(" ", "_"))) "Ho gaya." else "Text box focus mein nahi hai."
            }
            Regex("^(?:click|tap|press|dabao|dabaao)\\s+(?:on\\s+)?(.+)$|^(.+?)\\s+(?:par\\s+|pe\\s+|ko\\s+)?(?:click|tap|dabao|dabaao)(?:\\s+(?:karo|kar do))?$").find(t)?.let { m ->
                val target = (m.groupValues[1].ifEmpty { m.groupValues[2] }).replace(Regex("\\b(the|button|par|pe|on)\\b"), " ").replace(Regex("\\s+"), " ").trim()
                if (target.isNotEmpty() && !target.startsWith("play")) return if (acc == null) noAcc else if (acc.clickTextSmart(target)) "'$target' dabaya." else "'$target' screen par nahi mila."
            }
        }

        if (words <= 10 && !openVerb && !has("settings", "alarm", "अलार्म") && Regex("\\b(battery|charge|charging|time|samay|baje|date|tareekh|din)\\b").containsMatchIn(t)) {
            info = true
            val wantBat = has("battery", "charge", "charging")
            val wantTime = Regex("\\b(time|samay|baje)\\b").containsMatchIn(t)
            val wantDate = Regex("\\b(date|tareekh|din)\\b").containsMatchIn(t)
            return when {
                wantBat && !wantTime && !wantDate -> Device.battery()
                wantBat -> Device.battery() + " " + Device.clock()
                wantTime && wantDate -> Device.clock() + " " + Device.dateToday()
                wantDate -> Device.dateToday()
                else -> Device.clock()
            }
        }

        if (words <= 5) {
            when {
                has("next", "skip", "agla") -> return Device.media("next")
                has("previous", "pichla", "prev ") -> return Device.media("previous")
                has("pause") -> return Device.media("pause")
                Regex("^(play|resume|continue|chalao)$").matches(t) -> return Device.media("play")
            }
        }

        if (Regex("\\b(dial ?pad|dialer|keypad)\\b").containsMatchIn(t) && (openVerb || has("show", "dikhao"))) {
            return if (Device.launch(android.content.Intent(android.content.Intent.ACTION_DIAL))) "Dial pad khol diya." else "Dial pad nahi khula."
        }
        Regex("(?i)^\\s*(?:please\\s+)?(?:call|dial|ring)\\s+(.+?)\\s*$").find(t)?.let {
            val who = it.groupValues[1].replace(Regex("(?i)\\b(ko|karo|kar do|kardo|kar|kr|lagao|laga do|lagado|laga|please|zara)\\b"), " ").replace(Regex("\\s+"), " ").trim()
            if (who.isNotBlank() && !Device.mentionsOtherApp(who)) return Device.call(who)
        }
        Regex("(?i)^\\s*(?:please\\s+)?(.+?)\\s+(?:ko\\s+)?(?:call|phone|dial|ring|lagao|laga do|lagado|milao|connect)\\b.*$").find(t)?.let {
            val who = it.groupValues[1].replace(Regex("(?i)\\b(please|zara|mera|meri)\\b"), " ").replace(Regex("\\s+"), " ").trim()
            if (who.isNotBlank() && !Device.mentionsOtherApp(who)) return Device.call(who)
        }
        if (Regex("\\b(call|dial|phone|ring|lagao|laga)\\b").containsMatchIn(t) && !Device.mentionsOtherApp(t)) Device.extractNumber(t)?.let { return Device.dial(it) }
        Regex("^(?:call|dial)\\s+(.+)$").find(t)?.let { return Device.call(it.groupValues[1].replace(Regex("\\b(ko|karo|kar do|kardo|kar|kr|lagao|laga do|lagado|laga|please)\\b"), "").trim()) }
        Regex("^(.+?)\\s+(?:ko\\s+)?(?:call|dial|phone)(?:\\s+(?:karo|kar do|kardo|kar|kr|lagao|laga do|lagado|laga|dena|do|de|please))*$").find(t)?.let { return Device.call(it.groupValues[1].trim()) }

        Regex("^(?:search|google|khojo|dhundo|search for)\\s+(.+)$|^(.+?)\\s+(?:search|khojo|dhundo)(?:\\s+(?:karo|kar do))?$").find(t)?.let { m ->
            var q = (m.groupValues[1].ifEmpty { m.groupValues[2] }).trim()
            val yt = Regex("\\b(on|par|pe|in)\\s+youtube$|^youtube\\s+(on|par|pe)?\\s*").containsMatchIn(q)
            q = q.replace(Regex("\\b(on|par|pe|in)\\s+(youtube|google)$|^(youtube|google)\\s+(on|par|pe)?\\s*"), "").trim()
            if (q.isNotEmpty()) return if (yt) Device.openUrl("https://www.youtube.com/results?search_query=" + android.net.Uri.encode(q)) else Device.webSearch(q)
        }

        Regex("(?:navigate|directions|route)(?: to)?\\s+(.+)|take me to (.+)").find(t)?.let { m ->
            val dest = (m.groupValues[1].ifEmpty { m.groupValues[2] }).trim()
            if (dest.isNotEmpty()) return Device.navigate(dest, null)
        }
        Regex("^(.+?)\\s+(?:ka|ki|ke liye)\\s+(?:rasta|route|navigation|directions)").find(t)?.let { return Device.navigate(it.groupValues[1].trim(), null) }

        if (openVerb && words <= 6) {
            val name = t.replace(Regex("\\b(open|launch|kholo|khol|kholiye|kholna|chalu)\\b"), " ").replace(FILLER, " ").replace(Regex("\\s+"), " ").trim()
            if (name.isEmpty()) return null
            if (Regex("^[a-z0-9-]+(\\.[a-z]{2,})+(/\\S*)?$").matches(name)) return Device.openUrl(name)
            if (Device.findApp(name) != null) return Device.openApp(name, false)
            val tail = name.split(" ").takeLast(3).joinToString(" ")
            Device.findApp(tail)?.let { info -> return Device.openApp(info.label, false) }
            val head = name.split(" ").take(2).joinToString(" ")
            Device.findApp(head)?.let { info -> return Device.openApp(info.label, false) }
        }
        if (words <= 7) {
            val verbs = Regex("\\b(open|launch|kholo|khol|kholiye|kholna|kholdo|kholen|chalu|jao|chalo|go to|switch to)\\b")
            val stripped = t.replace(verbs, " ").replace(FILLER, " ").replace(Regex("\\s+"), " ").trim()
            val aloneApp = !verbs.containsMatchIn(t) && words <= 2 && t.length >= 5 && Device.findApp(t) != null
            if (stripped.isNotEmpty() && stripped.split(" ").size <= 3 && (verbs.containsMatchIn(t) || aloneApp))
                Device.findApp(stripped)?.let { return Device.openApp(it.label, false) }
        }
        run {
            val ord = Regex("\\b(pehla|pehle|first|1st|doosra|dusra|dusre|second|2nd|teesra|tisra|third|3rd|chautha|chauthe|fourth|4th|paanchva|panchva|fifth|5th)\\b").find(t)
            val noun = Regex("\\b(video|result|item|song|reel|post|link|channel|gaana)\\b").containsMatchIn(t)
            if (ord != null && noun && words <= 7) {
                val n = when (ord.groupValues[1]) {
                    "pehla", "pehle", "first", "1st" -> 1
                    "doosra", "dusra", "dusre", "second", "2nd" -> 2
                    "teesra", "tisra", "third", "3rd" -> 3
                    "chautha", "chauthe", "fourth", "4th" -> 4
                    else -> 5
                }
                val control = JarvisAccessibility.instance ?: return "Item dabane ke liye Setup mein Jarvis Control on kijiye."
                info = true
                return if (control.tapNth(n)) "$n number wale item par tap kiya." else "Screen par $n number wala item pakka nahi mila. Maine kuch nahi dabaya."
            }
        }
        Regex("\\b(?:quality|resolution|speed)\\b\\D{0,12}(\\d+(?:\\.\\d+)?)|^(\\d+(?:\\.\\d+)?)\\s*(?:p|x)\\s+(?:set|select|kar|karo|rakho|lagao)").find(t)?.let { m ->
            val num = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val control = JarvisAccessibility.instance ?: return "Setup mein Jarvis Control on kijiye."
            info = true
            return if (control.clickLabelStarting(num)) "$num wala option dabaya." else "Screen par '$num' wala option nahi dikha. Pehle quality ya speed ka menu kholiye."
        }
        Regex("^(.+?)\\s+(?:section\\s+|option\\s+|menu\\s+|tab\\s+|page\\s+)?(?:me|mein|par)\\s+(?:ja|jao|jana|chalo|click|tap)(?:\\s+(?:karo|kar do|kar|kardo))?$").find(t)?.let { m ->
            val target = m.groupValues[1].replace(Regex("\\b(section|option|menu|tab|page|ka|ki|ke)\\b"), " ").replace(Regex("\\s+"), " ").trim()
            if (target.length >= 2 && Device.findApp(target) == null) {
                val control = JarvisAccessibility.instance ?: return "Setup mein Jarvis Control on kijiye."
                info = true
                return if (control.clickTextOrOpenMenu(target)) "'$target' khol diya." else "'$target' screen par nahi mila."
            }
        }
        return null
    }
}
