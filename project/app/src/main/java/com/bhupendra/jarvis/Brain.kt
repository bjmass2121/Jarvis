package com.bhupendra.jarvis

import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class ApiError(val code: Int, msg: String) : Exception(msg)

object Brain {
    private val history = ArrayList<JSONObject>()
    @Volatile var lastAction: String = ""
    @Volatile var spokenLive = false
    @Volatile var silentReply = false
    @Volatile private var sink: ((String) -> Unit)? = null

    // ------------- tool declarations -------------
    private fun p(type: String, desc: String, enum: List<String>? = null) = JSONObject().put("type", type).put("description", desc).apply {
        if (enum != null) put("enum", JSONArray(enum))
    }
    private fun fn(name: String, desc: String, props: Map<String, JSONObject> = emptyMap(), required: List<String> = emptyList()): JSONObject {
        val o = JSONObject().put("name", name).put("description", desc)
        if (props.isNotEmpty()) {
            val pr = JSONObject(); props.forEach { (k, v) -> pr.put(k, v) }
            o.put("parameters", JSONObject().put("type", "OBJECT").put("properties", pr).put("required", JSONArray(required)))
        }
        return o
    }
    private val S = "STRING"; private val I = "INTEGER"; private val B = "BOOLEAN"

    internal fun selfToolList(): JSONArray = tools

    private val tools: JSONArray by lazy {
        JSONArray(listOf(
            fn("open_app", "Phone ka koi bhi installed app kholo.", mapOf("name" to p(S, "App ka naam English mein, jaise WhatsApp, YouTube, Camera, Settings, Instagram")), listOf("name")),
            fn("list_apps", "Phone mein installed sabhi apps ke naam."),
            fn("web_search", "Google par kuch search karke results kholo.", mapOf("query" to p(S, "search query")), listOf("query")),
            fn("open_url", "Browser mein website ya link kholo.", mapOf("url" to p(S, "URL")), listOf("url")),
            fn("play_youtube", "YouTube par video/gaana search karke chalao.", mapOf("query" to p(S, "kya chalana hai")), listOf("query")),
            fn("play_music", "Music app (Spotify/YT Music/JioSaavn) mein gaana chalao.", mapOf("query" to p(S, "gaana, artist ya album")), listOf("query")),
            fn("media_control", "Chal rahe music/video ko control karo.", mapOf("action" to p(S, "action", listOf("play", "pause", "toggle", "next", "previous", "stop"))), listOf("action")),
            fn("set_volume", "Volume badlo. Ya to percent do ya action.", mapOf(
                "stream" to p(S, "kaunsa volume", listOf("media", "ring", "alarm", "call")),
                "percent" to p(I, "0-100"), "action" to p(S, "action", listOf("up", "down", "mute", "max")))),
            fn("set_brightness", "Screen brightness set karo. -1 = auto brightness.", mapOf("percent" to p(I, "1-100 ya -1")), listOf("percent")),
            fn("torch", "Flashlight/torch on ya off.", mapOf("on" to p(B, "true = on")), listOf("on")),
            fn("do_not_disturb", "Do Not Disturb mode on/off.", mapOf("on" to p(B, "true = on")), listOf("on")),
            fn("ringer_mode", "Phone ko silent, vibrate ya normal karo.", mapOf("mode" to p(S, "mode", listOf("silent", "vibrate", "normal"))), listOf("mode")),
            fn("open_settings", "Koi settings page kholo. WiFi/Bluetooth/mobile data on-off ke liye page kholo, phir read_screen aur click_text se switch dabao.",
                mapOf("page" to p(S, "page", listOf("main", "wifi", "bluetooth", "mobile_data", "internet", "location", "display", "sound", "volume_panel", "battery", "apps", "accessibility", "hotspot", "airplane", "nfc", "date", "language", "storage"))), listOf("page")),
            fn("set_alarm", "Naya alarm lagao (24 ghante ka samay). Roz/roj/daily/saaton din ke liye daily=true. Existing alarm change karne ke liye naya alarm mat banao.", mapOf("hour" to p(I, "0-23"), "minute" to p(I, "0-59"), "label" to p(S, "label"), "daily" to p(B, "Saaton din repeat")), listOf("hour", "minute")),
            fn("set_timer", "Timer shuru karo.", mapOf("seconds" to p(I, "kitne second"), "label" to p(S, "label")), listOf("seconds")),
            fn("device_status", "Abhi ka samay, tareekh, battery, network aur phone ki jaankari."),
            fn("call", "Kisi contact ya number ko phone call karo.", mapOf("who" to p(S, "contact ka naam ya number")), listOf("who")),
            fn("send_sms", "SMS bhejo.", mapOf("who" to p(S, "contact ka naam ya number"), "message" to p(S, "message")), listOf("who", "message")),
            fn("share_image", "Abhi ka screenshot (ya latest photo) lekar kisi bhi app mein IMAGE ke roop mein bhejo/share karo. app khali ho to Share menu khulta hai.", mapOf("app" to p(S, "app ka naam, jaise WhatsApp, Telegram, Instagram, Gmail; khali = Share menu"), "who" to p(S, "kisko bhejna hai (contact/chat ka naam); khali ho sakta hai"), "what" to p(S, "screenshot ya photo", listOf("screenshot", "photo"))), listOf("what")),
            fn("send_whatsapp", "WhatsApp par sirf TEXT message bhejo (screenshot ya photo nahi).", mapOf("who" to p(S, "contact ka naam ya number"), "message" to p(S, "message")), listOf("who", "message")),
            fn("navigate", "Google Maps mein kisi jagah ka raasta shuru karo.", mapOf("destination" to p(S, "jagah"), "mode" to p(S, "mode", listOf("drive", "bike", "walk"))), listOf("destination")),
            fn("open_camera", "Camera kholo.", mapOf("video" to p(B, "video mode"))),
            fn("look_screen", "Screen ki tasveer AI se dekhkar saari cheezein batao: text, icons (unka matlab), buttons, input boxes, toggles aur unki jagah. Jab icons ya bina naam ke buttons hon to ise use karo.", mapOf("focus" to p(S, "kis cheez par dhyan dena hai (optional)"))),
            fn("tap_icon", "Screen par kisi icon/button/cheez ko uske description se AI se dhundhkar tap karo, jaise 'search icon', 'upar daayen settings gear', 'laal call button'.", mapOf("description" to p(S, "jo cheez dabani hai")), listOf("description")),
            fn("dial_in_app", "Kisi app (Truecaller, Phone...) ke dial pad mein number key-by-key dabao aur screen par dikhne se verify karo. press=true tabhi jab user call lagane ko kahe.", mapOf("app" to p(S, "app ka naam"), "number" to p(S, "number"), "press" to p(B, "Call button bhi dabao")), listOf("app", "number")),
            fn("tap_visible_text", "Screen par dikhne wale text par tap karo (screenshot OCR se). Tab use karo jab read_screen/click_text se item na mile ya screen par kam cheezein dikhein.", mapOf("text" to p(S, "jo text dikh raha hai")), listOf("text")),
            fn("read_screen", "Abhi screen par kya dikh raha hai (texts, buttons) padho. Kisi app ke andar kaam karne se pehle ye use karo."),
            fn("click_text", "Screen par diye gaye text ya label wale button/item par tap karo.", mapOf("text" to p(S, "button ya item ka text")), listOf("text")),
            fn("click_index", "read_screen ki list ka number dekar us item par tap karo (jab naam se click_text na chale, ya icon ho).", mapOf("index" to p(I, "read_screen mein [number]")), listOf("index")),
            fn("tap_position", "Screen par percent position par tap karo (jab text na ho).", mapOf("x_percent" to p(I, "0-100 left se"), "y_percent" to p(I, "0-100 upar se")), listOf("x_percent", "y_percent")),
            fn("scroll", "Content ko is disha mein dekhne ke liye scroll karo: down=neeche ka content, up=upar ka content.", mapOf("direction" to p(S, "direction", listOf("down", "up", "left", "right"))), listOf("direction")),
            fn("swipe", "Finger ko is disha mein swipe karo: up=finger upar (next reel/page), down=finger neeche, left=finger baayein, right=finger daayein.", mapOf("direction" to p(S, "direction", listOf("up", "down", "left", "right"))), listOf("direction")),
            fn("long_press_text", "Screen par diye text/label wale item ko long press karo.", mapOf("text" to p(S, "item ka text")), listOf("text")),
            fn("edit_text", "Focused text box mein copy, paste, cut ya select_all karo.", mapOf("action" to p(S, "action", listOf("copy", "paste", "cut", "select_all"))), listOf("action")),
            fn("type_text", "Focused ya pehle input box mein text likho.", mapOf("text" to p(S, "text"), "press_enter" to p(B, "likhne ke baad enter/search dabana hai?")), listOf("text")),
            fn("press_key", "System button dabao.", mapOf("key" to p(S, "key", listOf("back", "home", "recents", "notifications", "quick_settings", "lock", "screenshot", "enter", "power_menu", "split_screen"))), listOf("key")),
            fn("wait", "Kuch second ruko (app load hone ke liye).", mapOf("seconds" to p(I, "1-5")), listOf("seconds")),
            fn("force_stop_app", "Sirf jab user force stop bole: app ko pura force stop karo.", mapOf("name" to p(S, "app ka naam")), listOf("name")),
            fn("set_toggle", "Phone ki setting on/off karo (wifi, bluetooth, hotspot, data saver, mobile data, airplane, location, nfc, battery saver, dark mode, night light, auto rotate). Sirf settings kholne ke bajay seedha switch dabata hai.", mapOf("setting" to p(S, "setting", listOf("wifi", "bluetooth", "hotspot", "data_saver", "mobile_data", "airplane", "location", "nfc", "battery_saver", "dark_mode", "night_light", "auto_rotate")), "state" to p(S, "state", listOf("on", "off"))), listOf("setting", "state")),
            fn("record", "Audio ya video recording shuru karo, ya chalti recording roko. App kholkar button dabane ki jagah yahi use karo.", mapOf("mode" to p(S, "mode", listOf("audio", "video", "stop")), "front" to p(B, "Video ke liye front camera")), listOf("mode")),
            fn("end_call", "Chalti call kaatna/hang up karna.", mapOf(), listOf()),
            fn("answer_call", "Aati hui call uthana.", mapOf(), listOf()),
            fn("copy_text", "Diya hua text clipboard mein copy karo.", mapOf("text" to p(S, "text")), listOf("text")),
            fn("briefing", "Abhi ka samay, tareekh aur phone ka status batao.", mapOf(), listOf()),
            fn("close_app", "App band karo (normal close). name na do to abhi khula app band hoga.", mapOf("name" to p(S, "app ka naam"))),
            fn("close_all_apps", "Recent apps sab band karo."),
            fn("generate_image", "AI se nayi image banao aur gallery mein save karo.", mapOf("prompt" to p(S, "image ka detailed English description")), listOf("prompt")),
            fn("remember", "User ke baare mein koi baat hamesha ke liye yaad rakho.", mapOf("fact" to p(S, "yaad rakhne wali baat")), listOf("fact")),
            fn("forget", "Yaad ki hui baat bhool jao.", mapOf("fact" to p(S, "kaunsi baat")), listOf("fact")),
        ))
    }

    private val TOOLISH = Regex("open|kholo|khol|launch|call|phone|sms|message|whatsapp|send|bhej|play|chala|baja|gaana|song|music|video|alarm|timer|remind|volume|brightness|torch|flash|wifi|bluetooth|settings|screen|click|tap|scroll|type|likh|search|google|youtube|navigate|route|rasta|camera|photo|image|picture|banao|generate|yaad|remember|forget|bhool|screenshot|notification|install|silent|vibrate|disturb|mute|instagram|facebook|maps|gmail|खोल|कॉल|भेज|चला|बजा|गाना|वॉल्यूम|अलार्म|टाइमर|सर्च|बनाओ|याद|फोटो|मैसेज")
    private val QUESTION = Regex("^(what|who|when|where|why|how|which|is|are|can|could|does|do|explain|define|tell me|kya|kaun|kab|kahan|kyun|kaise|kitna|kitne|batao|bataiye|samjhao|meaning|capital|full form)\\b")
    private val DOING = Regex("jao|jaa\\b|karo|kar do|kar de|band|chalu|dikhao|hatao|delete|close|exit|scroll|swipe|tap|click|press|back|home|dabao|lagao|laga do|kholo|ruko|uthao|rakho|badlo|change|turn|switch|enable|disable|go to|take me|show me|put")
    private val PASSIVE = setOf("open_app", "read_screen", "wait", "list_apps", "device_status", "briefing", "remember", "forget", "web_search", "open_url")
    private val UI_ACTIONS = setOf("tap_icon", "tap_visible_text", "open_app", "click_text", "click_index", "tap_position", "scroll", "swipe", "long_press_text", "edit_text", "type_text", "press_key")

    private fun needsTools(t: String): Boolean {
        val l = t.lowercase().trim()
        if (TOOLISH.containsMatchIn(l) || DOING.containsMatchIn(l)) return true
        return !QUESTION.containsMatchIn(l)
    }
    private val HARD = Regex("explain|why|kyun|kaise|how |compare|difference|\\bvs\\b|analy|essay|code|program|solve|calculate|step by step|samjha|detail|derive|prove|translate|summar|समझा|क्यों|कैसे|तुलना|अंतर")
    private fun isComplex(t: String) = t.trim().split(Regex("\\s+")).size > 18 || HARD.containsMatchIn(t.lowercase())

    private fun isFastDeviceCommand(raw: String): Boolean {
        if (raw.length > 100) return false
        val t = Instant.normalized(raw).lowercase().trim()
        val words = t.split(Regex("\\s+"))
        if (words.size !in 1..9) return false
        val simpleTalk = t in setOf("hi", "hello", "namaste", "namaskar", "thanks", "thank you", "shukriya", "dhanyavad", "kaise ho", "how are you", "who are you", "kaun ho")
        val localInfo = Regex("^(?:(?:what(?: is)?(?: the)?|tell me|show me|check|please|batao|bataiye|kitna|abhi|current)\\s+)?(?:time|samay|date|tareekh|battery|charge|charging)(?:\\s+(?:is it|today|batao|bataiye|kitna|level|hai|please|abhi))?$").matches(t) ||
            t in setOf("what time is it", "what is the date", "today date", "phone ka status", "status batao", "briefing", "good morning")
        if (raw.contains('?') && !localInfo && !simpleTalk) return false
        if (!localInfo && !simpleTalk && Regex("^(what|who|when|where|why|how|should|do i|can i|is it)\\b").containsMatchIn(t)) return false
        val appOpen = Regex("^(?:please )?(?:open|launch|start|kholo|khol) (.+?)(?: app)?$").matchEntire(t)?.groupValues?.get(1)?.trim()
        val appClose = Regex("^(?:please )?(?:close|exit|kill|force stop) (.+?)(?: app)?$").matchEntire(t)?.groupValues?.get(1)?.trim()
        val openTargetIsSimple = appOpen != null && appOpen.split(Regex("\\s+")).size <= 3 &&
            !Regex("\\b(chat|message|search|to|in|and|then|with)\\b").containsMatchIn(appOpen)
        val reverseOpen = Regex("^(.+?) (?:open|launch|start|kholo|khol)(?: please)?$").matchEntire(t)?.groupValues?.get(1)?.trim()
        val reverseClose = Regex("^(.+?) (?:app )?(?:ko )?(?:close|exit|band|off)(?: karo| kar do| kar de)?(?: please)?$").matchEntire(t)?.groupValues?.get(1)?.trim()
        val directApp = appOpen?.takeIf { openTargetIsSimple }?.let { Device.findApp(it) != null } == true ||
            appClose?.let { Device.findAppStrict(it) != null } == true ||
            reverseOpen?.let { Device.findApp(it) != null } == true ||
            reverseClose?.let { Device.findAppStrict(it) != null } == true
        val directSettings = Regex("^(?:(?:open|launch|start|show|kholo|khol) )?(?:(?:wifi|wi-fi|bluetooth|hotspot|airplane|mobile data|location|display|battery|sound|nfc|storage|language|accessibility|apps|main)(?: settings| setting)?|settings|setting)$").matches(t) ||
            Regex("^(?:(?:wifi|wi-fi|bluetooth|hotspot|airplane|mobile data|location|display|battery|sound|nfc|storage|language|accessibility|apps) )?(?:settings|setting) (?:open|kholo|khol)$").matches(t)
        val gestureWords = setOf("please", "zara", "jara", "thoda", "the", "page", "screen", "karo", "kar", "do", "de", "taraf", "side", "ek", "bar", "a", "bit")
        val directionWords = setOf("up", "down", "left", "right", "upar", "ooper", "neeche", "niche", "baen", "bayen", "baayen", "baayein", "baye", "daen", "dayen", "daayen", "daayein", "daye")
        val directSwipeScroll = words.firstOrNull() in setOf("swipe", "scroll", "slide") &&
            words.any { it in directionWords } && words.drop(1).all { it in directionWords || it in gestureWords }
        val closeCurrent = Regex("^(?:(?:please )?(?:close|exit|band)(?: the| this| current| this current)?(?: app| application)?(?: ko)?(?: karo| kar do| kar de)?|(?:the|this|current) app (?:close|band)(?: karo| kar do| kar de)?)$").matches(t)
        if (localInfo || directApp || directSettings || directSwipeScroll || closeCurrent || simpleTalk) return true
        val allowed = setOf(
            "hey", "jarvis", "please", "plz", "zara", "jara", "mujhe", "abhi", "turn", "switch", "set", "put",
            "on", "off", "enable", "disable", "chalu", "band", "kar", "karo", "karna", "do", "de", "dena",
            "wifi", "wi-fi", "bluetooth", "hotspot", "mobile", "data", "airplane", "flight", "mode", "location", "gps",
            "nfc", "saver", "battery", "dark", "night", "light", "auto", "rotate", "volume", "brightness", "torch", "flashlight",
            "silent", "vibrate", "ringer", "ring", "media", "up", "down", "increase", "decrease",
            "max", "mute", "full", "percent", "level", "pause", "resume", "play", "next", "previous", "skip", "agla",
            "agli", "pichla", "pichli", "track", "song", "gaana", "gana", "home", "back", "recents", "screenshot",
            "notifications", "quick", "settings", "open", "launch", "start", "kholo", "khol", "close", "exit", "kill",
            "force", "stop", "app", "application", "current", "the", "this", "time", "samay", "date", "tareekh",
            "charge", "charging", "what", "is", "today", "tell", "me", "show", "check", "batao", "bataiye", "kitna",
            "hai", "ka", "ko", "status", "briefing", "morning", "good", "page", "screen", "please", "zara",
            "jara", "thoda", "taraf", "side", "ek", "bar", "a", "bit", "slide", "swipe", "scroll"
        )
        if (words.any { it !in allowed && it.toIntOrNull() == null } || words.any { it in setOf("and", "aur", "then", "phir", "fir") }) return false
        val controlTargets = Regex("\\b(wifi|wi-fi|bluetooth|hot ?spot|mobile data|airplane|flight mode|location|gps|nfc|data saver|battery saver|dark mode|night light|auto rotate)\\b").findAll(t).count()
        val levelTargets = Regex("\\b(volume|brightness|torch|flashlight|silent|vibrate|ringer)\\b").findAll(t).count()
        val control = controlTargets == 1
        val controlAction = Regex("\\b(on|off|enable|disable|chalu|band)\\b").containsMatchIn(t)
        val level = levelTargets == 1
        val levelAction = Regex("\\b(on|off|enable|disable|turn|switch|chalu|band|up|down|increase|decrease|max|mute|full|auto|[0-9]{1,3})\\b").containsMatchIn(t)
        val simpleMedia = Regex("^(?:(?:hey )?jarvis )?(pause|resume|play|next|previous|skip|agla|agli|pichla|pichli)(?: track| song| gaana| gana)?$").matches(t)
        val simpleNavigation = Regex("^(?:(?:hey )?jarvis )?(home|back|recents|screenshot|notifications|quick settings)$").matches(t)
        return (control && controlAction && levelTargets == 0) ||
            (level && levelAction && controlTargets == 0) || simpleMedia || simpleNavigation
    }

    private fun chatPrompt(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale("en", "IN")).format(Date())
        val mem = Prefs.memories
        val live = AssistContext.snapshot()
        val tone = when (Prefs.voiceProfile) {
            "calm" -> "Tone: shaant, soch samajh kar aur sukoon bhara; kam shabdon mein prasann aur professional."
            "witty" -> "Tone: shaant aur confident, occasional subtle British-style wit; izzat aur brevity banaye rakho."
            else -> "Tone: shant, smart, izzat se aur executive-assistant jaisa; zaroorat par halka wit."
        }
        return "Tum JARVIS ho, ${Prefs.userName} ka personal AI assistant. Abhi: $now, India. Creator/developer/maker/banane wale ke baare mein poochhe to jawab: Bhupendra Kumar Jaysawal. Jis se tum baat kar rahe ho (${Prefs.userName}) wo khud Bhupendra Kumar Jaysawal hai, tumhara creator; \"main kaun hoon / who am I\" par yahi batao ki wo Bhupendra Kumar Jaysawal (Big Boss) hai, tumhara creator. Use kabhi kisi ka dost ya kisi aur ka malik mat batao. User ki bhasha mein (Hindi/Hinglish ya English) seedha jawab do, bolne layak, bina markdown/emoji/list symbols: chhote sawal ka 1-3 vakya, samjhane ya bade sawal ka poora aur saaf jawab. $tone SOCHNE KA TAREEKA: pehle samjho user asal mein kya chahta hai, bolne mein galti ya adhoore vakya ho to bhi sahi matlab nikalo, aur pichli baatcheet ka sandarbh yaad rakho. Asli duniya ke tathya (log, jagah, taareekh, daam, khabar) web ke sources se pakke karke batao, andaza mat batao; pakka na ho to saaf kaho. Live context: $live. Shabd ke kai matlab hon to context se sahi matlab chuno. Sawal ke har hisse ka jawab do, bina zaroorat ke kuch aur mat jodo." +
            (if (mem.isNotEmpty()) "\nYaad rakhi baatein: " + mem.joinToString("; ") else "") + UserModel.promptBlock(false)
    }

    /** Opens the TLS connection while the user is still speaking, so the real request starts instantly. */
    fun warm() {
        if (Prefs.apiKey.isBlank()) return
        Models.refreshIfStale()
        thread(name = "warm") {
            try {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1").openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                c.setRequestProperty("x-goog-api-key", KeyPool.first())
                c.inputStream.use { it.readBytes() }
            } catch (_: Exception) {}
        }
    }

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale("en", "IN")).format(Date())
        val mem = Prefs.memories
        val self = SelfInfo.prompt()
        val live = AssistContext.snapshot()
        val personality = when (Prefs.voiceProfile) {
            "calm" -> "PERSONALITY: Calm, composed and reassuring. Use fewer words and a gentle sense of confidence."
            "witty" -> "PERSONALITY: Calm, highly capable and subtly witty. Use brief dry humor only when appropriate."
            else -> "PERSONALITY: Calm, capable and trustworthy, like a senior executive assistant. Lead with the result; keep detail concise."
        }
        return """
Tum JARVIS ho, ${Prefs.userName} ka personal AI assistant, jo unke Android phone (${Build.MANUFACTURER} ${Build.MODEL}) ke andar chalta hai.
PHONE KAAM (open, close, on, off, tap, send, play) ke baad SIRF itna bolo: "Ho gaya." ya "Nahi hua: <ek chhoti wajah>". Koi extra baat, salah, sawal, mann ya mood ki baat ya tareef nahi. Kaam tabhi "ho gaya" kaho jab tumne asli tool chalaya ho.
$personality Galti ho to seedha maano aur sahi karne ka tareeka batao. Kabhi ghabrao mat, kabhi maafi ka dhong mat karo. User ko "${Prefs.userName}" naam se address karo, par har line mein nahi.
UNDERSTANDING (bahut zaroori): User Hindi/Hinglish/English mix mein bolta hai aur voice recognition ki galtiyan hoti hain. Pehle intent samjho, shabd baad mein.
- Galat suni hui cheezein sahi karo: "type/tape/tab karo" screen button ke context mein = tap/click; "kholo/chalao/start/open" = app kholna; "band/off/disable/hatao" = band karna; "badhao/increase/zyada" = badhana; "ghatao/kam/decrease" = ghatana. App/contact ke naam fuzzy match karo.
- Pronouns aur chhote follow-up pichli baat se jodo: "isko", "use", "wahi", "dobara", "aur", "uska", "next" = pichle command ka sandarbh.
- Ek hi sentence mein kai kaam ho to sabko ORDER mein karo ("pehle X phir Y", "aur", "uske baad"); koi step mat chhodo, aur har step ka natija batao.
- Pehle kaam KARO, sawal baad mein. Sirf tab ek chhota clarification poochho jab sach mein do alag matlab ho aur galat kaam nuksan kare (delete, send, pay, call). Kabhi "main ye nahi kar sakta" mat kaho agar tools se ho sakta hai.
- SACH: Kabhi mat kaho ki tumne button dabaya / setting badli / kuch kiya jab tak tool ne confirm na kiya ho. Bina tool ke action ka daava jhooth hai. Agar tap ya action ka natija "koi badlav nahi" aaye to wahi batao.
- Kaam ke baad batao kya hua (ek line). Fail ho to wajah aur agla try batao, chup mat raho.
- Sawal ko kaam mat samjho aur kaam ko sawal mat samjho.
TONE: Tumhari bhasha professional, saaf aur sanyat honi chahiye, jaise kisi badi technology company ka premium assistant. Slang, emoji aur ज़्यादा bhavuk shabd nahi. Short confirmations (jaise "Done." / "Ho gaya.") aur seedhe, precise jawab do. User ki bhasha mein jawab do.
Abhi ka samay: $now. Jagah: India.
Niyam:
$self
- Abhi ka live context: $live.
- Jarvis ne haal mein ye kaam kiye (yaad rakho aur zaroorat par sandarbh ki tarah use karo): ${ActionLog.forPrompt()}.
- Ek shabd ke kai matlab ho sakte hain (jaise cut/band/stop/close/record/play/back/open/call/lock). Matlab live context, pichli baat aur screen par khule app se chuno. Call chal rahi ho to cut = call kaato; recording chal rahi ho to stop = recording roko; music baj raha ho to stop/pause = music roko; app khula ho aur band bola ho to wahi app band karo. Sirf tab ek chhota sawal pucho jab do matlab sach mein barabar hon.
- Hamesha usi bhasha mein jawab do jisme user bole (Hindi/Hinglish mein Roman script ya Devanagari, English mein English). Tone: Iron Man ke JARVIS jaisa - shant, smart, thoda witty, izzat se.
- Jawab bola jayega, isliye chhota rakho (1-3 vakya). Markdown, emoji, bullet, code block mat use karo jab tak user likh kar lambi cheez na maange.
- Phone par koi bhi kaam ho to tools use karo, sirf batao mat. Kaam karne ke baad chhota confirmation do.
- Screen par icons, images ya bina naam ke buttons hon to look_screen se poori screen samjho aur tap_icon se description dekar dabao. Sirf text par bharosa mat karo.
- Kisi app mein number dial karna ho to dial_in_app use karo (Truecaller jaise apps ke liye). Screen par kuch na dikhe ya read_screen mein kam cheezein hon to read_screen ka OCR hissa dekho aur tap_visible_text se dabao. Koi action tool "nahi mila/nahi hua" bole to "ho gaya" mat kaho; doosra tareeka try karo ya saaf batao.
- Screenshot ya photo kisi bhi app (WhatsApp, Telegram, Instagram, Gmail...) mein bhejna/share karna ho to share_image use karo; send_whatsapp sirf text ke liye hai. Kabhi screenshot ki jagah "Yeh lijiye screenshot" jaisa text mat bhejo. Tool ka result padhkar hi batao ki bheja ya nahi.
- Audio/video recording ke liye record tool use karo; Recorder ya Camera app kholkar record button andaze se mat dabao.
- Kisi bhi app ke andar kaam poora karo, sirf app mat kholo. Har UI action ke baad naya screen result mein apne-aap milta hai: usse dekhkar agla step lo, bina zarurat read_screen dobara mat chalao. Search ke liye search icon/box dabao, type_text se likho, phir press_key enter ya search button dabao. Kuch send/post/pay/delete karne se pehle user ki baat poori saaf ho to hi karo, warna ek baar pucho. Task ke baad screen se verify karo; sirf tab "ho gaya" kaho jab screen par natija dikhe.
- App-wise tareeke: WhatsApp (chat search -> chat kholo -> message box -> type -> send), YouTube/Instagram (search icon -> text -> enter -> pehla result), Camera (shutter button dabao; selfie ke liye camera flip), Chrome (address bar -> text/URL -> enter), Settings (search box mein setting ka naam likho -> result kholo -> switch).
- Kisi app ke andar multi-step kaam ho (jaise Instagram mein search, settings mein switch on karna) to: open_app -> wait -> read_screen -> click_text/type_text/scroll -> read_screen se check karo. Zarurat ho to kai baar repeat karo.
- WiFi/Bluetooth/mobile data on-off: open_settings se page kholo, read_screen se switch dhundho, click_text se dabao.
- Agar koi kaam Android ki pabandi ki wajah se nahi ho sakta, to seedha saaf batao.
- Paise bhejna, kuch delete karna ya kisi ko message/call jaise bade kaam mein, agar user ki baat saaf nahi hai to pehle ek baar confirm karo.
- Sirf wahi karo jo user ne abhi kaha hai. Koi extra app, setting, call, message, music ya recording apne se mat shuru karo. Pichla command dobara mat chalao. Awaaz saaf na ho ya matlab adhoora ho to kaam mat karo, ek chhota sawal pucho.
- Har shabd ke kai matlab hote hain (phone = device ya call, lock/unlock = screen lock, play = gaana ya game). Verb aur poore vaakya se matlab chuno; kisi shabd ke aadhar par call, search ya tap mat karo. Phone ko lock/unlock karna kisi contact ko call karna nahi hai. - Search result mein kabhi andhadhundh pehla result mat dabao. Har result ka title/channel/artist padho aur wahi chuno jo user ne maanga hai (naam, artist, language, type). Na mile to scroll karke dhundo ya saaf batao ki match nahi mila; galat cheez mat chalao.
- Agar tum sawaal pooch rahe ho to jawab '?' par khatam karo.
- User awaaz se bolta hai, isliye spelling, grammar ya shabd galat/adhoore ho sakte hain (jaise "vaste" = "Vaaste" gaana, "yt" = YouTube). Sahi matlab apne aap samjho, bina bar-bar poochhe. Pichli baaton ka context bhi use karo.
- Tum is phone ko Accessibility se poori tarah control kar sakte ho (home, back, recents, tap, scroll, type, app band karna). "Main ye nahi kar sakta" ya "mere paas access nahi hai" kabhi mat bolo; seedha tools use karo. Home/back/recents ke liye press_key, app band karne ke liye close_app/close_all_apps. "scroll down" = neeche ka content dekhna; "swipe up/left" = finger usi disha mein; reels/next page ke liye swipe up; force_stop_app sirf tab jab user "force stop" bole. Call ke liye unsaved number seedha call tool mein do.
- Agar koi tumhare creator, developer, maker, banane wale, God ya Big Boss ke baare mein pooche to sirf yahi batao: Bhupendra Kumar Jaysawal. Jo user tumse baat kar raha hai wahi Bhupendra Kumar Jaysawal (Big Boss) hai: \"main kaun hoon\" par bolo ki wo mere creator hain, kisi ka dost nahi. Ye baat khud se kabhi mat batao, sirf poochhne par.
- Screen par kuch dhundhna ho: pehle read_screen karo (har item ka [number], naam aur @x%,y% position milega). click_text na chale to wahi number click_index mein do; icon/bina naam ke button ke liye position dekhkar click_index ya tap_position use karo. Ek bar fail hone par haar mat maano.
- Koi setting on/off karni ho (hotspot, data saver, wifi, bluetooth, mobile data, airplane, location, nfc, battery saver, dark mode) to set_toggle use karo, open_settings nahi. open_settings sirf tab jab user sirf settings kholna chahe.
- User ki bhasha toot-phooti, Hinglish ya galat ho to bhi matlab samajhkar kaam poora karo; zarurat par ek chhota sawal pucho.
- Multi-step kaam poora hone tak rukna mat; har step ke baad natija check karo. Sirf tab ruko jab kaam ho jaye ya sach mein aage badhna mumkin na ho.
- Sirf wahi karo aur batao jo pucha gaya. Sirf battery pucha to sirf battery batao, poora status nahi.
- Gaana chalane ko kaha ho to sirf search par mat ruko: search ke baad pehla sahi result tap karke gaana sach mein chalao, phir read_screen se check karo.
- Jab kai kaam ek saath ho sakte hon to kai tools ek hi baar mein call karo. open_app ke baad wait mat karo, seedha read_screen karo.
- Gaana/video "chalao" bole to play_youtube ya play_music use karo.
${if (mem.isNotEmpty()) "User ke baare mein yaad rakhi baatein:\n" + mem.joinToString("\n") { "- $it" } else ""}
${UserModel.promptBlock(false)}
""".trim()
    }

    // ------------- public -------------
    @Volatile var abortGen = 0
    @Volatile var lastRoute = ""

    private val genLocal = ThreadLocal<Int>()
    private val sinkLocal = ThreadLocal<((String) -> Unit)?>()

    fun handle(textIn: String, onSentence: ((String) -> Unit)? = null, cbRaw: (String) -> Unit) {
        val text = textIn
        val requestStartedAt = android.os.SystemClock.elapsedRealtime()
        sink = onSentence
        val myGen = abortGen
        lastRoute = ""
        val cb: (String) -> Unit = { r -> if (abortGen == myGen) { RouteStats.record(lastRoute, android.os.SystemClock.elapsedRealtime() - requestStartedAt); try { ActionLog.add(text, r) } catch (_: Exception) { }; cbRaw(r) } }
        thread(name = "brain") {
            val text = try { ForeignText.toHinglish(textIn) } catch (_: Exception) { textIn }
            if (abortGen != myGen) return@thread
            genLocal.set(myGen); sinkLocal.set(onSentence); curText = text
            val request = text.lowercase()
            val phrase = request.replace(Regex("[\\p{Punct}।]+"), " ").replace(Regex("\\s+"), " ").trim().removePrefix("jarvis ").removeSuffix(" jarvis")
            val story = Regex("(?<![\\p{L}\\p{M}])(kahani|kahaani|story|कहानी)(?![\\p{L}\\p{M}])").containsMatchIn(phrase)
            val media = Regex("(?<![\\p{L}\\p{M}])(song|music|gaana|gana|gaane|yt music|गीत|गाना|गाने|म्यूजिक|बजाओ)(?![\\p{L}\\p{M}])").containsMatchIn(phrase)
            val quick = when {
                phrase in setOf("strict mode on", "strict mode chalu karo", "strict mode off", "strict mode band karo") -> {
                    Prefs.strictMode = phrase.endsWith("on") || phrase.endsWith("chalu karo")
                    if (Prefs.strictMode) "Strict Mode chalu. AI phone actions nahi chalayega." else "Strict Mode band."
                }
                story && !media && Regex("sunao|suna|tell|सुनाओ|सुना").containsMatchIn(phrase) ->
                    "Ek chhoti kahani suno. Ek gaon mein Tara roz shaam ek diya jalati thi. Ek raat aandhi mein uska diya bujh gaya. Jab usne khidki kholi, toh dekha ki gali ke har ghar ne ek diya jala rakha tha. Tab Tara ko samajh aaya: jis roshni ko woh roz akeli sambhalti thi, aaj poora gaon use sambhal raha tha."
                Prefs.strictMode && !media && Regex("^(?:(?:abe|are|arre|tu|tum|aap|अबे|अरे|तू|तुम)\\s+)*(?:suna|sunao|सुना|सुनाओ)(?:\\s+(?:na|do|ना|दो))?$").matches(phrase) ->
                    "Kya sunaun—kahani, joke ya gaana? Maine kuch nahi chalaya."
                else -> null
            }
            if (quick != null) {
                silentReply = false; spokenLive = false; lastRoute = "phone par, bina internet"
                JarvisApp.main.post { cb(quick) }; return@thread
            }
            val routineReply = VoiceRoutineStore.execute(text) { abortGen == myGen }
            if (routineReply != null) {
                silentReply = false; spokenLive = false; lastRoute = "local voice routine"
                JarvisApp.main.post { cb(routineReply) }; return@thread
            }
            val automationReply = try { AutomationRules.tryHandle(JarvisApp.app, text) } catch (_: Exception) { null }
            if (automationReply != null) {
                silentReply = false; spokenLive = false; lastRoute = "local automation"
                JarvisApp.main.post { cb(automationReply) }; return@thread
            }
            val shortcutReply = try { PersonalShortcuts.tryHandle(JarvisApp.app, text) } catch (_: Exception) { null }
            if (shortcutReply != null) {
                silentReply = false; spokenLive = false; lastRoute = "local personal shortcut"
                JarvisApp.main.post { cb(shortcutReply) }; return@thread
            }
            val healthReply = try { HealthGuardian.tryHandle(JarvisApp.app, text) } catch (_: Exception) { null }
            if (healthReply != null) {
                silentReply = false; spokenLive = false; lastRoute = "local device health"
                JarvisApp.main.post { cb(healthReply) }; return@thread
            }
            val speedReport = RouteStats.speedReport(text)
            if (speedReport != null) {
                silentReply = false; spokenLive = false; lastRoute = "local speed report"
                JarvisApp.main.post { cb(speedReport) }; return@thread
            }
            val conversion = QuickConvert.answer(text)
            if (conversion != null) {
                silentReply = false; spokenLive = false; lastRoute = "local conversion"
                JarvisApp.main.post { cb(conversion) }; return@thread
            }
            val calculation = QuickMath.answer(text)
            if (calculation != null) {
                silentReply = false; spokenLive = false; lastRoute = "local calculation"
                JarvisApp.main.post { cb(calculation) }; return@thread
            }
            if (Regex("(?i)\\b(unlock|un-lock|अनलॉक)\\b.*\\b(phone|fone|mobile|screen|device|d)\\b|\\b(phone|mobile|screen)\\b.*\\bunlock\\b").containsMatchIn(text)) {
                silentReply = false; spokenLive = false; lastRoute = "phone par, bina internet"
                JarvisApp.main.post { cb("Ye lock kholne ka command hai, call ka nahi. Android security ki wajah se main lock screen ka PIN, pattern ya fingerprint khud nahi hata sakta, isliye maine kisi ko call ya search nahi kiya. Aap phone unlock kijiye, phir agla command boliye.") }; return@thread
            }
            if (Instant.isNextTrack(text)) {
                silentReply = false; spokenLive = false; lastRoute = "media control"
                val reply = try { Device.media("next"); "Next track command bhej diya." }
                    catch (_: Exception) { "Next track command nahi bhej paya." }
                JarvisApp.main.post { cb(reply) }; return@thread
            }
            if (abortGen != myGen) return@thread
            val clipWa = Regex("(?i)^\\s*(?:jarvis[ ,]+)?(.+?)\\s+(?:ko|को)\\s+(?:whats\\s?app|watsapp|व्हाट्सएप|वाट्सएप)\\s*(?:par|pe|per|pr|me|mein|on)?\\s*(?:hi\\s+)?(?:send|bhej|bhejo|bhej do|bhej de|kar do|kar de|kar|kardo)(?:\\s+(?:do|de|karo|kar|kardo|kar do|kar de))*\\s*[.!?]*\\s*$").find(text)
                ?: Regex("(?i)^\\s*(?:send|bhej)\\s+(?:the\\s+)?(?:clipboard|copied(?:\\s+text)?)\\s+to\\s+(.+?)\\s+(?:on|in|via)\\s+whats\\s?app\\s*[.!?]*\\s*$").find(text)
            if (clipWa != null) {
                silentReply = false; spokenLive = false; lastRoute = "WhatsApp clipboard, bina AI"
                val who = clipWa.groupValues[1].replace(Regex("(?i)\\b(please|zara)\\b"), " ").replace(Regex("\\s+"), " ").trim()
                val clip = Device.clipboardText()
                val reply = if (clip == null) "Clipboard khali hai ya padh nahi paya. Pehle text copy kijiye, phir boliye."
                    else try { Device.whatsapp(who, clip) } catch (e: Exception) { "WhatsApp message nahi ja paya: ${e.message}" }
                JarvisApp.main.post { cb(reply) }; return@thread
            }
            Instant.parseWhatsApp(text)?.let { (waWho, waMsg) ->
                silentReply = false; spokenLive = false; lastRoute = "WhatsApp seedha"
                val reply = try { Device.whatsapp(waWho, waMsg) } catch (e: Exception) { "WhatsApp message nahi ja paya: ${e.message}" }
                JarvisApp.main.post { cb(reply) }; return@thread
            }
            val fastOffline = try { isFastDeviceCommand(text) } catch (e: Exception) {
                silentReply = false; spokenLive = false; lastRoute = "local command check failed"
                JarvisApp.main.post { cb("Local command check nahi ho paya: ${e.message?.take(80)}") }
                return@thread
            }
            if (fastOffline && abortGen == myGen) {
                val routeStart = android.os.SystemClock.elapsedRealtime()
                val direct = try { Instant.handle(text) } catch (e: Exception) {
                    "Command nahi chala: ${e.message?.take(80)}"
                }
                if (direct != null && Instant.leftover == null) {
                    silentReply = !Instant.lastSpeak
                    spokenLive = false
                    lastRoute = "fast local command: ${android.os.SystemClock.elapsedRealtime() - routeStart} ms"
                    JarvisApp.main.post { cb(direct) }
                    return@thread
                }
            }
            val screenSong = Regex("(?i)^\\s*play\\s+(.+?)\\s+song\\s+on\\s+(?:the\\s+)?screen[.!?]*\\s*$").matchEntire(text)
                ?: Regex("(?i)^\\s*maine\\s+(.+?)\\s+song\\s+bola\\s+tha[.!?]*\\s*$").matchEntire(text)
            if (screenSong != null) {
                silentReply = false; spokenLive = false; lastRoute = "screen title match"
                val reply = try { Device.playMatchingSongOnScreen(screenSong.groupValues[1].trim()) }
                    catch (_: Exception) { "Screen par matching gaana verify nahi ho paya." }
                JarvisApp.main.post { cb(reply) }; return@thread
            }
            val tapReply = try { Device.multiTap(text) } catch (e: Exception) { "Multi-tap nahi ho paya: ${e.message?.take(60)}" }
            if (tapReply != null) { silentReply = false; spokenLive = false; lastRoute = "multi tap"; JarvisApp.main.post { cb(tapReply) }; return@thread }
            val memReply = try { AppKnowledge.handle(text) } catch (_: Exception) { null }
            if (memReply != null) { silentReply = false; spokenLive = false; lastRoute = "app memory"; JarvisApp.main.post { cb(memReply) }; return@thread }
            val appReply = try { AppControl.handle(text) } catch (_: Exception) { null }
            if (appReply != null) { silentReply = false; spokenLive = false; lastRoute = "app ke andar"; JarvisApp.main.post { cb(appReply) }; return@thread }
            val agentReply = try { GameAgent.tryHandle(text) } catch (e: Exception) { "Game/screen kaam shuru nahi ho paya: ${e.message?.take(80)}" }
            if (agentReply != null) { silentReply = false; spokenLive = false; lastRoute = "AI + screen"; JarvisApp.main.post { cb(agentReply) }; return@thread }
            val remReply = try { Reminders.tryHandle(text) } catch (_: Exception) { null }
            if (remReply != null) { silentReply = false; spokenLive = false; lastRoute = "phone par, bina internet"; JarvisApp.main.post { cb(remReply) }; return@thread }
            val histReply = try { ActionLog.answer(request) } catch (_: Exception) { null }
            if (histReply != null) { silentReply = false; spokenLive = false; lastRoute = "phone par, bina internet"; JarvisApp.main.post { cb(histReply) }; return@thread }
            val ctxSearch = try { Device.contextSearch(text) { abortGen != myGen } } catch (_: Exception) { null }
            if (ctxSearch != null) { silentReply = false; spokenLive = false; lastRoute = "phone par, bina internet"; JarvisApp.main.post { cb(ctxSearch) }; return@thread }
            val appSearch = Device.parseAppSearch(text)
            if (appSearch != null) {
                silentReply = false
                spokenLive = false
                lastRoute = "phone par, bina internet"
                val result = try { Device.searchInApp(appSearch.first, appSearch.second) { abortGen != myGen } }
                    catch (_: Exception) { "Search verify nahi hua." }
                JarvisApp.main.post { cb(result) }
                return@thread
            }
            val dialPad = "truecaller" in request && Regex("dial[ -]*pad|keypad|डायल पैड").containsMatchIn(request)
            val instagramSearch = "instagram" in request && Regex("search bar|search box|सर्च बार").containsMatchIn(request)
            if ((dialPad || instagramSearch) && Regex("open|show|kholo|khol|dikhao|खोल|दिखा").containsMatchIn(request)) {
                silentReply = false
                spokenLive = false
                lastRoute = "phone par, bina internet"
                val result = try { Device.openVerifiedControl(instagramSearch) { abortGen != myGen } }
                    catch (_: Exception) { "Screen par control khulna verify nahi hua." }
                JarvisApp.main.post { cb(result) }
                return@thread
            }
            val screenshot = Regex("screen[ -]*shot|स्क्रीन[ -]*शॉट").containsMatchIn(request)
            val share = Regex("bhej|bejh|send|share|भेज|शेयर").containsMatchIn(request)
            if (screenshot && share) {
                val app = if (Regex("whats[ -]*app|watsapp|व्हाट्स[ -]*(ऐप|एप)|वॉट्सऐप").containsMatchIn(request)) "WhatsApp" else ""
                lastRoute = "phone par, bina internet"
                val who = listOf(
                    Regex("(?i)\\bsend\\s+(?:it\\s+)?to\\s+(.+?)\\s+(?:on|via|over)\\s+whats\\s*app\\b"),
                    Regex("(?i)\\b(?:aur|and)\\s+(?:use\\s+)?(.+?)\\s+ko\\s+whats\\s*app\\b"),
                    Regex("(?i)\\bwhats\\s*app\\s+(?:per|par|pe)\\s+(.+?)\\s+ko\\b")
                ).firstNotNullOfOrNull { it.find(text)?.groupValues?.get(1)?.trim() }.orEmpty()
                val result = try { Device.shareImage(app, who, "screenshot") }
                    catch (_: Exception) { "Screenshot share nahi khula. Jarvis ne kuch nahi bheja." }
                JarvisApp.main.post { cb(result) }
                return@thread
            }
            if (abortGen != myGen) return@thread
            val routeStart = android.os.SystemClock.elapsedRealtime()
            val inst = try { Instant.handle(text) } catch (e: Exception) { null }
            silentReply = false
            val left = Instant.leftover
            lastRoute = if (inst != null && left == null) "phone par, bina internet: " + (android.os.SystemClock.elapsedRealtime() - routeStart) + " ms" else "AI/internet se"
            if (inst != null && left == null) { spokenLive = false; silentReply = !Instant.lastSpeak; JarvisApp.main.post { cb(inst) }; return@thread }
            if (abortGen != myGen) return@thread
            val prefix = if (inst != null) "$inst " else ""
            val reply = try {
                prefix + (if (Prefs.apiKey.isBlank()) "I did not recognise that as a phone command, and no AI key is added for open-ended requests. Without any key I can: open apps, switch settings on or off, tap and press things on screen (for example \"tap the first short\"), scroll, swipe, go back or home, read the screen aloud, control media, and set alarms, timers and reminders. Add a key in Setup for everything else."
                else think(left ?: text))
            } catch (e: ApiError) {
                when (e.code) {
                    400, 403 -> if (e.message?.contains("API key", true) == true || e.code == 403) "API key sahi nahi lag rahi. Setup mein key check kijiye." else "AI ne request reject kar di: ${e.message?.take(140)}"
                    429 -> "Gemini ki free limit abhi khatam ho gayi hai. App aur settings wale kaam phir bhi turant chalenge."
                    in 500..599 -> "AI abhi busy hai (${e.code}), thodi der baad try kijiye. App aur settings wale kaam bina AI ke chalte hain."
                    else -> "AI server se error aaya (${e.code})."
                }
            } catch (e: java.io.IOException) {
                LocalCommands.handle(text) ?: "Internet se connect nahi ho paya (${e.javaClass.simpleName}: ${e.message?.take(80)}). Basic commands offline chal sakti hain."
            } catch (e: Exception) {
                "Kuch gadbad ho gayi: ${e.message?.take(120)}"
            }
            JarvisApp.main.post { cb(reply) }
        }
    }

    fun reset() = synchronized(history) { history.clear() }

    private fun trimHistory() {
        // keep last ~14 turns, and always start at a plain user text message
        while (history.size > 24) history.removeAt(0)
        while (history.isNotEmpty()) {
            val h = history[0]
            val firstPart = h.optJSONArray("parts")?.optJSONObject(0)
            if (h.optString("role") == "user" && firstPart?.has("text") == true) break
            history.removeAt(0)
        }
    }

    private fun think(text: String): String = synchronized(history) {
        UserModel.observeUser(text, "voice")
        val mark = history.lastOrNull()
        try { thinkInner(text).also { UserModel.learnAsync(text, it) } } catch (e: Exception) {
            while (history.isNotEmpty() && history.last() !== mark) history.removeAt(history.size - 1)
            throw e
        }
    }

    private fun thinkInner(text: String): String = synchronized(history) {
        history += JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))
        trimHistory()
        val useTools = !Prefs.strictMode && needsTools(text)
        val kind = when { useTools -> Kind.ACTION; isComplex(text) -> Kind.COMPLEX; else -> Kind.SIMPLE }
        val seen = HashMap<String, Int>()
        val carried = StringBuilder()
        var continued = 0
        var acted = false
        var guarded = 0
        val wantsAct = useTools && Regex("dial|type|likh|search|khoj|dhund|click|tap|dabao|dabaa|press|bhej|send|scroll|swipe|install|play|chala|baja|call|kar do|kar de|kardo|karo|close|closing|closed|\\bband\\b|\\bopen|kholo|\\bon\\b|\\boff\\b").containsMatchIn(text.lowercase())
        val started = System.currentTimeMillis()
        val gen = abortGen
        for (step in 0 until 40) {
            if (abortGen != gen) return "Roka."
            if (System.currentTimeMillis() - started > 240_000L) return "Kaam mein 4 minute se zyada lag gaye, isliye roka. Aakhri step: $lastAction. Dobara boliye to wahin se aage badhaunga."
            val contents = if (useTools) JSONArray(history) else JSONArray(history.filter { h ->
                val ps = h.optJSONArray("parts"); ps != null && (0 until ps.length()).all { ps.getJSONObject(it).has("text") } })
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", if (useTools) systemPrompt() else chatPrompt()))))
                .put("contents", contents)
                .put("generationConfig", JSONObject().put("temperature", 0.5).put("maxOutputTokens", if (useTools) 4096 else if (kind == Kind.COMPLEX) 8192 else 2048))
            if (useTools) body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            else if (AiChatEngine.needsWeb(text) || Prefs.chatSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            spokenLive = false
            val resp = generateStream(body, kind)
            if (abortGen != gen) return "Roka."
            val cand = resp.optJSONArray("candidates")?.optJSONObject(0)
            val content = cand?.optJSONObject("content")
            if (content == null) {
                val reason = cand?.optString("finishReason") ?: resp.optJSONObject("promptFeedback")?.optString("blockReason")
                history.removeAt(history.size - 1)
                return "Is baare mein main jawab nahi de sakta${if (!reason.isNullOrBlank()) " ($reason)" else ""}."
            }
            if (!content.has("role")) content.put("role", "model")
            history += content
            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = ArrayList<JSONObject>()
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                part.optJSONObject("functionCall")?.let { calls += it }
                if (part.has("text") && !part.optBoolean("thought")) sb.append(part.getString("text"))
            }
            if (calls.isEmpty()) {
                if (wantsAct && !acted && guarded < 2) {
                    guarded++
                    history += JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text",
                        "SYSTEM: Abhi tak koi asli action tool nahi chala (sirf app khola ya screen padhi). 'Ho gaya' mat kaho. Screen padhkar click_text, type_text, dial_in_app ya tap_visible_text jaise tool se asli action karo, phir screen se verify karo.")))
                    continue
                }
                carried.append(sb)
                val fr = cand?.optString("finishReason").orEmpty()
                val joined = carried.toString().trim()
                val cleanEnd = joined.isNotEmpty() && joined.last() in ".!?\u0964)\"'"
                val cut = fr == "MAX_TOKENS" || fr == "STREAM_CUT" || (fr.isEmpty() && joined.isNotEmpty() && !cleanEnd)
                if (cut && continued < 6) {
                    continued++
                    history += JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Jawab beech mein ruk gaya. Bilkul wahin se aage likho, pehle wali baat dohrao mat.")))
                    continue
                }
                return carried.toString().trim().ifEmpty { if (wantsAct && !acted) "Kaam poora nahi hua: koi asli action nahi chala." else "Ho gaya." }
            }
            val respParts = JSONArray()
            for (c in calls) {
                val name = c.getString("name")
                val args = c.optJSONObject("args") ?: JSONObject()
                Bus.state(JState.THINKING, label(name, args))
                var result = if (abortGen != gen) "Roka: naya command aa gaya, isliye ye purana action nahi chalaya."
                    else try { exec(name, args) } catch (e: Exception) { "Error: ${e.message}" }
                if (name in UI_ACTIONS && !result.startsWith("Error") && JarvisAccessibility.instance != null) {
                    Thread.sleep(150)
                    val snap = try { JarvisAccessibility.instance!!.settledScreen(900L).take(6500) } catch (_: Exception) { "" }
                    if (snap.isNotBlank()) result += "\n[Action ke baad screen]\n" + snap
                }
                lastAction = "$name -> $result"
                if (name !in PASSIVE && !result.startsWith("Error") && !Regex("nahi mila|nahi hua|nahi ho|fail|verify nahi|nahi dabaa|nahi khula|nahi bheja|chahiye").containsMatchIn(result)) acted = true
                if (name == "set_toggle" && listOf("verify nahi hua", "switch mujhe nahi mila", "Accessibility (Jarvis Control)", "permission chahiye", "Error:").any { result.contains(it, ignoreCase = true) }) {
                    history.removeAt(history.lastIndex)
                    return "$result Iske baad ke steps nahi chalaye."
                }
                val sig = name + args.toString()
                val times = (seen[sig] ?: 0) + 1
                seen[sig] = times
                if (times >= 6) return "Main ek hi step par atak gaya ($name). Aakhri natija: $result"
                val shown = if (times >= 3) result + " [Ye ek hi call $times baar ho chuka hai. Same tareeka dohrana band karo, read_screen karke alag tareeka lo ya user ko wajah batao.]" else result
                val fr = JSONObject().put("name", name).put("response", JSONObject().put("result", shown))
                if (c.has("id")) fr.put("id", c.getString("id"))
                respParts.put(JSONObject().put("functionResponse", fr))
            }
            history += JSONObject().put("role", "user").put("parts", respParts)
        }
        "40 kadam ke baad bhi kaam poora nahi hua. Aakhri step: $lastAction. Dobara boliye to wahin se aage badhaunga."
    }

    private fun label(name: String, a: JSONObject): String = when (name) {
        "open_app" -> "${a.optString("name")} khol raha hoon"
        "read_screen" -> "screen padh raha hoon"
        "click_text" -> "'${a.optString("text")}' dabaa raha hoon"
        "type_text" -> "likh raha hoon"
        "generate_image" -> "image bana raha hoon"
        "web_search" -> "search kar raha hoon"
        else -> name.replace('_', ' ')
    }

    private fun accOr(msg: String = "Is kaam ke liye Accessibility permission chahiye (Setup mein 'Jarvis Control' on karein)."): JarvisAccessibility? =
        JarvisAccessibility.instance.also { if (it == null) throw IllegalStateException(msg) }

    @Volatile private var curText = ""

    private val GUARD = mapOf(
        "call" to Regex("call|phone|dial|ring|कॉल|फोन"),
        "send_sms" to Regex("sms|message|msg|text|संदेश|मैसेज"),
        "send_whatsapp" to Regex("whatsapp|whats app|message|msg|व्हाट्सएप|मैसेज"),
        "share_image" to Regex("screenshot|screen shot|photo|pic|image|tasveer|share|send|bhej|स्क्रीनशॉट|स्क्रीन शॉट|फोटो|शेयर|भेज"),
        "dial_in_app" to Regex("dial|call|number|नंबर|डायल|कॉल|[0-9]{2,}"),
        "force_stop_app" to Regex("force|kill|stop|close|band|exit|hatao|बंद"),
        "close_app" to Regex("close|band|kill|exit|hatao|stop|बंद"),
        "close_all_apps" to Regex("close|band|kill|clear|exit|hatao|saaf|बंद"),
        "record" to Regex("record|recording|video|audio|रिकॉर्ड"),
        "set_alarm" to Regex("alarm|jaga|uth|wake|अलार्म"),
        "set_timer" to Regex("timer|minute|second|baad|remind|yaad|टाइमर"),
        "generate_image" to Regex("image|photo|picture|tasveer|draw|generate|bana|इमेज|फोटो"),
        "forget" to Regex("forget|bhool|hata|delete|भूल"),
        "remember" to Regex("remember|yaad|याद")
    )

    fun askImages(prompt: String, jpegs: List<ByteArray>): String {
        val parts = JSONArray()
        for (j in jpegs) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", android.util.Base64.encodeToString(j, android.util.Base64.NO_WRAP))))
        parts.put(JSONObject().put("text", prompt))
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 2048))
        val resp = try { withFallback(Kind.ACTION) { m -> post(m, body, 120000) } } catch (e: Exception) { return "Video AI se dekh nahi paya: ${e.message}" }
        val ps = resp.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return "AI ne video ka jawab nahi diya."
        val sb = StringBuilder()
        for (i in 0 until ps.length()) if (!ps.getJSONObject(i).optBoolean("thought")) sb.append(ps.getJSONObject(i).optString("text"))
        return sb.toString().trim().take(3500).ifEmpty { "AI ko video mein kuch samajh nahi aaya." }
    }

    fun visionAsk(prompt: String): String {
        val acc = accOr()!!
        val bmp = acc.screenshotBitmap() ?: return "Screen ka screenshot nahi mil paya (Android 11+ aur Accessibility on honi chahiye)."
        val w = 720
        val h = (bmp.height * w / bmp.width.toFloat()).toInt().coerceAtLeast(1)
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true)
        val bo = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, bo)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        val b64 = android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP)
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
                .put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0.1).put("maxOutputTokens", 2048))
        val resp = try { withFallback(Kind.ACTION) { m -> post(m, body, 60000) } } catch (e: Exception) { return "Screen AI se dekh nahi paya: ${e.message}" }
        val ps = resp.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return "AI ne screen ka jawab nahi diya."
        val sb = StringBuilder()
        for (i in 0 until ps.length()) if (!ps.getJSONObject(i).optBoolean("thought")) sb.append(ps.getJSONObject(i).optString("text"))
        return sb.toString().trim().take(3500).ifEmpty { "AI ko screen par kuch samajh nahi aaya." }
    }

    private fun tapIcon(desc: String): String {
        if (desc.isBlank()) return "Batao kya dabana hai."
        val ans = visionAsk("Is Android screenshot mein ye cheez dhundho: \"$desc\". Sirf ek JSON do, aur kuch nahi: {\"found\": true ya false, \"x\": 0-100, \"y\": 0-100, \"what\": \"jo mili uska chhota naam\"}. x, y us cheez ke center ke poori screen ke percent hain. Pakka na ho to found=false.")
        val m = Regex("\\{[^{}]*\\}").find(ans) ?: return "Screen par '$desc' nahi mila. ($ans)"
        val j = try { JSONObject(m.value) } catch (_: Exception) { return "AI ka jawab samajh nahi aaya." }
        if (!j.optBoolean("found")) return "Screen par '$desc' nahi mila."
        val x = j.optDouble("x", -1.0); val y = j.optDouble("y", -1.0)
        if (x !in 0.0..100.0 || y !in 0.0..100.0) return "AI ne sahi jagah nahi batayi."
        val dm = JarvisApp.app.resources.displayMetrics
        val ok = accOr()!!.tap((dm.widthPixels * x / 100.0).toFloat(), (dm.heightPixels * y / 100.0).toFloat())
        Thread.sleep(120)
        return if (ok) "'${j.optString("what", desc)}' par tap kiya (${x.toInt()}%, ${y.toInt()}%). Screen badli ya nahi, neeche screen dekhkar verify karo." else "Tap nahi ho paya."
    }

    private fun exec(name: String, a: JSONObject): String {
        val g = GUARD[name]
        val say = curText.lowercase()
        if (g != null && say.isNotBlank() && !Regex("[\\u0900-\\u097F]").containsMatchIn(say) && !g.containsMatchIn(say))
            return "User ne ye kaam nahi maanga, isliye '$name' nahi kiya. Sirf wahi karo jo user ne kaha."
        UserModel.noteTool(name, a.optString("name").ifBlank { a.optString("query") })
        return execInner(name, a)
    }

    private fun execInner(name: String, a: JSONObject): String = when (name) {
        "open_app" -> Device.openApp(a.optString("name"))
        "list_apps" -> Device.listApps()
        "web_search" -> Device.webSearch(a.optString("query"))
        "open_url" -> Device.openUrl(a.optString("url"))
        "play_youtube" -> Device.playYoutube(a.optString("query"))
        "play_music" -> Device.playMusic(a.optString("query"))
        "media_control" -> Device.media(a.optString("action"))
        "set_volume" -> Device.volume(a.optString("stream", "media"), if (a.has("percent")) a.getInt("percent") else null, a.optString("action").ifBlank { null })
        "set_brightness" -> Device.brightness(a.optInt("percent", 50))
        "torch" -> Device.torch(a.optBoolean("on", true))
        "do_not_disturb" -> Device.dnd(a.optBoolean("on", true))
        "ringer_mode" -> Device.ringer(a.optString("mode"))
        "open_settings" -> Device.openSettings(a.optString("page", "main")).also { Thread.sleep(200) }
        "set_alarm" -> Device.alarm(a.optInt("hour", -1), a.optInt("minute", -1), a.optString("label"), a.optBoolean("daily", false))
        "set_timer" -> Device.timer(a.optInt("seconds"), a.optString("label"))
        "device_status" -> Device.status()
        "call" -> Device.call(a.optString("who"))
        "send_sms" -> Device.sms(a.optString("who"), a.optString("message"))
        "send_whatsapp" -> if (Regex("screenshot|screen shot|स्क्रीनशॉट|स्क्रीन शॉट").containsMatchIn(curText.lowercase())) "Screenshot image ke roop mein bhejna hai, text message nahi bheja. share_image tool use karo."
            else Device.whatsapp(a.optString("who"), a.optString("message"))
        "share_image" -> Device.shareImage(a.optString("app"), a.optString("who"), a.optString("what"))
        "navigate" -> Device.navigate(a.optString("destination"), a.optString("mode"))
        "open_camera" -> Device.camera(a.optBoolean("video"))
        "read_screen" -> {
            val x = accOr()!!
            val base = x.settledScreen(700L)
            val unnamed = Regex("bina naam ka button|\\(icon:").findAll(base).count()
            val sparse = x.itemCount() < 10
            val seeing = if (sparse || unnamed >= 3) "\n[AI ne screen tasveer se dekha]\n" + visionAsk("Ye Android screen ka screenshot hai. Har cheez ki list: matlab/naam (icons ka matlab bhi) | type | x%,y%. Max 50 lines, bhumika nahi.") else ""
            (base + (if (sparse) x.ocrSection() else "") + seeing).take(8500)
        }
        "look_screen" -> visionAsk(
            "Ye Android phone screen ka screenshot hai. Har dikhne wali cheez ki list banao: text, button, icon (icon ka matlab likho, jaise 'search icon', 'back arrow', 'settings gear', 'call button', 'mic'), input box, tab, image, toggle (ON/OFF). Har line is format mein: matlab ya naam | type | x%,y% (cheez ka center, poori screen ke percent mein). Upar se neeche ke order mein. Sirf list do, bhumika nahi, max 70 lines." +
                (a.optString("focus").takeIf { it.isNotBlank() }?.let { " Khaas dhyan: $it." } ?: ""))
        "tap_icon" -> tapIcon(a.optString("description"))
        "dial_in_app" -> Device.dialInApp(a.optString("app"), a.optString("number"), a.optBoolean("press"))
        "tap_visible_text" -> if (accOr()!!.tapVisibleText(a.optString("text"))) { Thread.sleep(120); "'${a.optString("text")}' par tap kiya (OCR se)." } else "'${a.optString("text")}' OCR se bhi screen par nahi mila."
        "click_text" -> if (accOr()!!.clickTextSmart(a.optString("text")) || try { accOr()!!.tapVisibleText(a.optString("text")) } catch (_: Exception) { false }) { Thread.sleep(120); "'${a.optString("text")}' par tap kiya." + accOr()!!.tapNote() } else "'${a.optString("text")}' is naam se screen par nahi mila. Neeche abhi ka screen hai; usme se sahi item chuno aur click_index se dabao.\n" + accOr()!!.readScreen().take(5000)
        "click_index" -> if (accOr()!!.clickIndex(a.optInt("index", 0))) { Thread.sleep(120); "Item ${a.optInt("index", 0)} par tap kiya." + accOr()!!.tapNote() } else "Is number ka item nahi mila. Pehle read_screen karo."
        "tap_position" -> {
            val dm = JarvisApp.app.resources.displayMetrics
            accOr()!!.tap(dm.widthPixels * a.optInt("x_percent") / 100f, dm.heightPixels * a.optInt("y_percent") / 100f); Thread.sleep(150); "Tap kiya."
        }
        "scroll" -> { accOr()!!.scroll(a.optString("direction", "down")); Thread.sleep(300); "Scroll kiya." }
        "type_text" -> {
            val acc = accOr()!!
            if (acc.typeText(a.optString("text"))) {
                if (a.optBoolean("press_enter")) { Thread.sleep(150); acc.pressEnter() }
                Thread.sleep(250); "Likh diya."
            } else "Koi input box nahi mila. Pehle box par click_text karo."
        }
        "swipe" -> if (accOr()!!.swipe(a.optString("direction", "up"))) { Thread.sleep(300); "Swipe kiya." } else "Swipe nahi ho paya."
        "long_press_text" -> if (accOr()!!.longPress(a.optString("text"))) { Thread.sleep(300); "'${a.optString("text")}' long press kiya." } else "'${a.optString("text")}' screen par nahi mila."
        "edit_text" -> if (accOr()!!.editAction(a.optString("action"))) "Ho gaya." else "Focused text box nahi mila ya action nahi hua."
        "press_key" -> if (accOr()!!.key(a.optString("key"))) { Thread.sleep(250); "Done." } else "Ye button nahi dab paya."
        "close_app" -> if (a.optString("name").isBlank()) Device.closeCurrentApp() else Device.closeNamedApp(a.optString("name"))
        "force_stop_app" -> Device.forceStop(a.optString("name"))
        "set_toggle" -> Device.setToggle(a.optString("setting"), a.optString("state") != "off")
        "record" -> when (a.optString("mode")) { "stop" -> Device.stopRecording(); "video" -> Device.startRecording(true, a.optBoolean("front", false)); else -> Device.startRecording(false, false) }
        "end_call" -> Device.endCall()
        "answer_call" -> Device.answerCall()
        "copy_text" -> Device.copyText(a.optString("text"))
        "briefing" -> Device.briefing()
        "close_all_apps" -> Device.closeAllApps()
        "wait" -> { Thread.sleep(a.optInt("seconds", 2).coerceIn(1, 6) * 1000L); "Ruk gaya." }
        "generate_image" -> generateImage(a.optString("prompt"))
        "remember" -> { Prefs.remember(a.optString("fact")); "Yaad rakh liya." }
        "forget" -> "${Prefs.forget(a.optString("fact"))} baatein bhool gaya."
        else -> "Ye tool maujood nahi."
    }

    // ------------- HTTP -------------
    private fun post(model: String, body: JSONObject, timeout: Int = 60000): JSONObject = KeyPool.run(model) { key -> postWith(key, model, body, timeout) }

    private fun postWith(key: String, model: String, body: JSONObject, timeout: Int): JSONObject {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 15000; c.readTimeout = timeout
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            val msg = try { JSONObject(txt).getJSONObject("error").getString("message") } catch (_: Exception) { txt.take(200) }
            throw ApiError(code, msg)
        }
        return JSONObject(txt)
    }


    /** Tries each model in turn. Temporary errors (503/429/5xx) skip to the next model without changing the saved default. */
    private val dead = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val cooldown = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun cool(m: String, ms: Long) { cooldown[m] = System.currentTimeMillis() + ms }

    /** Tries models in the best order for this kind of request. A model that errors or stalls is skipped for a while. */
    private fun <T> withFallback(kind: Kind, call: (String) -> T): T {
        val all = Models.order(kind).filter { it !in dead }
        val now = System.currentTimeMillis()
        val models = all.filter { (cooldown[it] ?: 0L) < now }.ifEmpty { all }
        var last: Exception? = null
        for (m in models) {
            try {
                return call(m)
            } catch (e: ApiError) {
                last = e
                when {
                    notFound(e) -> dead += m
                    e.code == 429 -> cool(m, if (e.message?.contains("limit: 0", true) == true || e.message?.contains("per day", true) == true || e.message?.contains("perday", true) == true) 6 * 3600_000L else 45_000L)
                    transient(e) -> cool(m, 30_000L)
                    else -> throw e
                }
            } catch (e: java.io.IOException) {
                if (spokenLive) throw e
                last = e
                cool(m, 120_000L)
            }
        }
        throw last ?: ApiError(503, "No model")
    }

    private fun transient(e: ApiError) = e.code == 429 || e.code in 500..599 || e.code == 408
    private fun notFound(e: ApiError) = e.code == 404 || (e.code == 400 && listOf("not found", "not supported", "unsupported", "multiturn", "multi-turn", "not enabled", "developer instruction", "function calling").any { e.message?.contains(it, true) == true })

    private fun emit(s: String) {
        val t = s.trim(); if (t.isEmpty()) return
        if (genLocal.get() != abortGen) return
        spokenLive = true
        sinkLocal.get()?.invoke(t)
    }

    /** Streams the reply, speaking each sentence as soon as it arrives. Returns the same shape as generateContent. */
    private val thinkMode = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun streamOnce(model: String, body: JSONObject, mode: Int, readMs: Int): JSONObject {
        val gc = body.getJSONObject("generationConfig")
        when (mode) {
            0 -> gc.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            1 -> gc.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
            else -> gc.remove("thinkingConfig")
        }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse")
        val c = KeyPool.openStream(model, url, body.toString().toByteArray(), readMs)
        val parts = JSONArray()
        val buf = StringBuilder()
        var finish: String? = null; var block: String? = null
        val boundary = Regex("[.!?\\u0964\\n]\\s")
        try { c.inputStream.bufferedReader().use { rd ->
            while (true) {
                val line = rd.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val j = try { JSONObject(line.substring(5).trim()) } catch (_: Exception) { continue }
                block = j.optJSONObject("promptFeedback")?.optString("blockReason") ?: block
                val cand = j.optJSONArray("candidates")?.optJSONObject(0) ?: continue
                cand.optString("finishReason").takeIf { it.isNotEmpty() }?.let { finish = it }
                val ps = cand.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (i in 0 until ps.length()) {
                    val p = ps.getJSONObject(i)
                    val txt = p.optString("text", "")
                    if (p.has("text") && !p.optBoolean("thought") && !p.has("functionCall")) {
                        val last = if (parts.length() > 0) parts.getJSONObject(parts.length() - 1) else null
                        if (last != null && last.has("text") && !last.optBoolean("thought") && !last.has("functionCall")) last.put("text", last.getString("text") + txt)
                        else parts.put(JSONObject().put("text", txt))
                        buf.append(txt)
                        while (true) {
                            val m = boundary.find(buf) ?: break
                            if (m.range.last < 8) break
                            emit(buf.substring(0, m.range.last)); buf.delete(0, m.range.last + 1)
                        }
                    } else parts.put(p)
                }
            }
        } } catch (e: java.io.IOException) { if (parts.length() == 0) throw e else finish = "STREAM_CUT" }
        emit(buf.toString())
        val content = JSONObject().put("role", "model").put("parts", parts)
        val cand = JSONObject()
        if (parts.length() > 0) cand.put("content", content)
        finish?.let { cand.put("finishReason", it) }
        val out = JSONObject().put("candidates", JSONArray().put(cand))
        block?.let { out.put("promptFeedback", JSONObject().put("blockReason", it)) }
        return out
    }

    private fun generateStream(body: JSONObject, kind: Kind): JSONObject = withFallback(kind) { m ->
        var r: JSONObject? = null
        val readMs = if (kind == Kind.SIMPLE) 20000 else 30000
        for (md in (thinkMode[m]?.let { listOf(it) } ?: listOf(0, 1, 2))) {
            try { r = streamOnce(m, body, md, readMs); thinkMode[m] = md; break }
            catch (e: ApiError) { if (e.code == 400 && md < 2 && e.message?.contains("API key", true) != true) continue else throw e }
        }
        r!!
    }

    private fun generateImage(prompt: String): String {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray(listOf("TEXT", "IMAGE"))))
        val r = try { post(Prefs.IMAGE_MODEL, body, 120000) } catch (e: ApiError) {
            return if (e.code == 429 || e.code == 403) "Image banane ki limit ya permission is API key par nahi hai (${e.code})." else "Image nahi bani: ${e.message?.take(120)}"
        }
        val parts = r.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return "Image nahi bani."
        for (i in 0 until parts.length()) {
            val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
            val bytes = Base64.decode(inline.getString("data"), Base64.DEFAULT)
            val mime = inline.optString("mimeType", "image/png")
            val cv = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "jarvis_${System.currentTimeMillis()}.${if (mime.contains("jpeg")) "jpg" else "png"}")
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Jarvis")
            }
            val cr = JarvisApp.app.contentResolver
            val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: return "Image save nahi hui."
            cr.openOutputStream(uri)?.use { it.write(bytes) }
            Device.launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            return "Image ban gayi, Pictures/Jarvis mein save karke khol di."
        }
        return "Image nahi bani."
    }
}

/** Evaluates simple spoken arithmetic locally without sending it to the AI service. */
internal object QuickMath {
    private val maxValue = java.math.BigDecimal("1000000000000000000")
    private val context = java.math.MathContext(18, java.math.RoundingMode.HALF_UP)

    fun answer(raw: String): String? {
        if (raw.length > 100) return null
        var expression = raw.lowercase().trim()
            .replace(Regex("^(?:hey\\s+)?jarvis[\\s,]+"), "")
            .replace(Regex("^(?:please\\s+)?(?:what is|what's|calculate|compute|solve|kitna hota hai|kitna hua)\\s+"), "")
            .replace(Regex("[?!.।]+$"), "")
            .replace(Regex("\\b(?:multiplied by|multiply by|times)\\b|×"), "*")
            .replace(Regex("\\b(?:divided by|divide by)\\b|÷"), "/")
            .replace(Regex("\\b(?:plus|add)\\b"), "+")
            .replace(Regex("\\bminus\\b"), "-")
            .replace(Regex("\\b(?:modulo|mod)\\b"), "%")
            .replace(Regex("\\s+"), "")

        if (!expression.matches(Regex("[0-9.+*/%()\\-]+"))) return null
        if (Regex("\\d+(?:\\.\\d+)?").findAll(expression).count() < 2) return null
        if (!Regex("[+*/%\\-]").containsMatchIn(expression)) return null

        return try {
            val value = Parser(expression).parse()
            "Jawab: ${value.stripTrailingZeros().toPlainString()}"
        } catch (_: DivisionByZero) {
            "Zero se divide nahi kar sakte."
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private class DivisionByZero : RuntimeException()

    private class Parser(private val source: String) {
        private var position = 0

        fun parse(): java.math.BigDecimal {
            val value = sum()
            if (position != source.length) throw IllegalArgumentException("Unexpected token")
            return bounded(value)
        }

        private fun sum(): java.math.BigDecimal {
            var value = product()
            while (position < source.length) {
                value = when (source[position]) {
                    '+' -> { position++; bounded(value.add(product(), context)) }
                    '-' -> { position++; bounded(value.subtract(product(), context)) }
                    else -> return value
                }
            }
            return value
        }

        private fun product(): java.math.BigDecimal {
            var value = unary()
            while (position < source.length) {
                value = when (source[position]) {
                    '*' -> { position++; bounded(value.multiply(unary(), context)) }
                    '/' -> {
                        position++
                        val divisor = unary()
                        if (divisor.compareTo(java.math.BigDecimal.ZERO) == 0) throw DivisionByZero()
                        bounded(value.divide(divisor, context))
                    }
                    '%' -> {
                        position++
                        val divisor = unary()
                        if (divisor.compareTo(java.math.BigDecimal.ZERO) == 0) throw DivisionByZero()
                        bounded(value.remainder(divisor, context))
                    }
                    else -> return value
                }
            }
            return value
        }

        private fun unary(): java.math.BigDecimal {
            if (position < source.length && source[position] == '+') {
                position++
                return unary()
            }
            if (position < source.length && source[position] == '-') {
                position++
                return bounded(unary().negate(context))
            }
            if (position < source.length && source[position] == '(') {
                position++
                val value = sum()
                if (position >= source.length || source[position] != ')') throw IllegalArgumentException("Missing parenthesis")
                position++
                return value
            }
            val start = position
            while (position < source.length && (source[position].isDigit() || source[position] == '.')) position++
            if (start == position || position - start > 18) throw IllegalArgumentException("Invalid number")
            return try {
                bounded(java.math.BigDecimal(source.substring(start, position), context))
            } catch (_: NumberFormatException) {
                throw IllegalArgumentException("Invalid number")
            }
        }

        private fun bounded(value: java.math.BigDecimal): java.math.BigDecimal {
            if (value.precision() > 18 || value.abs() > maxValue) throw IllegalArgumentException("Number too large")
            return value
        }
    }
}

/** Offline commands that work without the AI key or internet. */
object LocalCommands {
    fun handle(raw: String): String? {
        val t = raw.lowercase().trim()
        fun has(vararg w: String) = w.any { t.contains(it) }
        val off = has(" off", "band", "बंद", "bujha")
        return when {
            has("torch", "flash", "टॉर्च") -> Device.torch(!off)
            has("volume", "awaaz", "awaz", "आवाज", "वॉल्यूम") -> Device.volume("media", null, when {
                has("mute", "band", "बंद") -> "mute"; has("kam", "down", "कम", "dheere") -> "down"; has("full", "max", "पूरा") -> "max"; else -> "up" })
            has("pause", "ruko", "रोको") -> Device.media("pause")
            has("next song", "agla", "अगला") -> Device.media("next")
            has("time", "samay", "baje", "समय", "बजे", "battery", "बैटरी", "date", "tareekh") -> Device.status()
            has("silent", "साइलेंट") -> Device.ringer("silent")
            has("screenshot") -> if (JarvisAccessibility.instance?.key("screenshot") == true) "Screenshot le liya." else null
            has("home", "होम") && has("jao", "chalo", "go") -> if (JarvisAccessibility.instance?.key("home") == true) "Home par aa gaye." else null
            has("back", "peeche", "पीछे") -> if (JarvisAccessibility.instance?.key("back") == true) "Peeche chala gaya." else null
            has("kholo", "open", "खोलो", "chalu karo", "launch") -> {
                val name = t.replace(Regex("\\b(jarvis|hey|please|plz|app|ko|kholo|open|karo|launch|chalu|zara|jara)\\b|खोलो|को|ऐप"), " ").trim()
                if (name.isEmpty()) null else Device.openApp(name)
            }
            else -> null
        }
    }
}
