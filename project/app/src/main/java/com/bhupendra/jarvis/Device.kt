package com.bhupendra.jarvis

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** All the things Jarvis can physically do on the phone. Every function returns a short result string. */
object Device {
    private val ctx: Context get() = JarvisApp.app
    private val acc get() = JarvisAccessibility.instance

    private fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun launch(i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            (acc ?: ctx).startActivity(i); true
        } catch (e: Exception) { false }
    }

    // ---------------- apps ----------------
    data class AppInfo(val label: String, val pkg: String)

    @Volatile private var appCache: List<AppInfo>? = null
    @Volatile private var appCacheAt = 0L
    fun hasExactApp(name: String): Boolean = installedApps().any { it.label.equals(name.trim(), true) }

    fun installedApps(): List<AppInfo> {
        val cached = appCache
        if (cached != null && System.currentTimeMillis() - appCacheAt < 60_000L) return cached
        val fresh = loadInstalledApps()
        appCache = fresh; appCacheAt = System.currentTimeMillis()
        return fresh
    }

    private fun loadInstalledApps(): List<AppInfo> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0).map { AppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName) }.distinctBy { it.pkg }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9\\u0900-\\u097F]"), "")

    /** Exact label/alias match only, so "net" cannot close an unrelated package like ECINET. */
    @Volatile var lastClosed: String = ""


    fun openWhatsAppNumber(number: String): String {
        val digits = number.filter { it.isDigit() }.takeLast(10)
        if (digits.length != 10) return "Screen par poora 10 digit number nahi mila."
        val url = "https://wa.me/91$digits"
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "WhatsApp me $digits khul raha hai."
        } catch (e: Exception) { "WhatsApp nahi khula: ${e.message}" }
    }

    fun findAppStrict(name: String): AppInfo? {
        val q = norm(name)
        if (q.length < 2) return null
        val aliases = mapOf("yt" to "youtube", "insta" to "instagram", "fb" to "facebook", "whatsup" to "whatsapp",
            "watsapp" to "whatsapp", "playstore" to "playstore", "setting" to "settings", "msg" to "messages")
        val target = aliases[q] ?: q
        return installedApps().firstOrNull { norm(it.label) == target }
            ?: if (target.length >= 6) installedApps().firstOrNull { norm(it.label).startsWith(target) } else null
    }

    fun findApp(name: String): AppInfo? {
        val q = norm(name)
        if (q.isEmpty()) return null
        val aliases = mapOf("yt" to "youtube", "insta" to "instagram", "fb" to "facebook", "gpay" to "googlepay",
            "playstore" to "playstore", "camera" to "camera", "settings" to "settings", "setting" to "settings",
            "whatsup" to "whatsapp", "watsapp" to "whatsapp", "phonepay" to "phonepe", "maps" to "maps", "gallery" to "gallery",
            "chrome" to "chrome", "calculator" to "calculator", "photos" to "photos", "message" to "messages", "messages" to "messages")
        val target = aliases[q] ?: q
        val apps = installedApps()
        apps.firstOrNull { norm(it.label) == target }?.let { return it }
        apps.firstOrNull { norm(it.label).startsWith(target) }?.let { return it }
        apps.firstOrNull { norm(it.label).contains(target) }?.let { return it }
        apps.firstOrNull { it.pkg.lowercase().contains(target) }?.let { return it }
        if (q.length >= 4) apps.map { it to Fuzzy.lev(norm(it.label), target) }.filter { it.second <= (if (q.length >= 7) 2 else 1) }.minByOrNull { it.second }?.let { return it.first }
        if (target == "gallery") apps.firstOrNull { norm(it.label).contains("album") || norm(it.label).contains("photo") }?.let { return it }
        apps.firstOrNull { Phonetic.same(name, it.label) }?.let { return it }
        return null
    }

    fun openApp(name: String, settle: Boolean = true): String {
        val a = findApp(name) ?: return "Phone mein '$name' naam ka app nahi mila."
        val i = ctx.packageManager.getLaunchIntentForPackage(a.pkg) ?: return "${a.label} khul nahi paya."
        return if (launch(i)) { ActionLog.noteApp(a.label); if (settle) Thread.sleep(60); "${a.label} khol diya." } else "${a.label} kholne ki permission nahi mili (Setup mein 'background pop-up' allow karein)."
    }

    fun listApps(): String = installedApps().map { it.label }.sorted().joinToString(", ")

    // ---------------- web / media ----------------
    fun webSearch(q: String): String {
        val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", q)
        if (launch(i)) return "Google par '$q' search kar diya."
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        return "Browser mein '$q' search kar diya."
    }

    fun openUrl(url: String): String {
        val u = if (url.startsWith("http")) url else "https://$url"
        return if (launch(Intent(Intent.ACTION_VIEW, Uri.parse(u)))) "$u khol diya." else "Link nahi khula."
    }

    private val NOISE = setOf("song", "songs", "video", "videos", "official", "full", "hd", "audio", "lyrics", "gaana", "gaane", "gana", "new", "latest", "by", "the", "and", "of", "ka", "ki", "ke", "ek", "mp3", "music", "play", "wala", "wali", "koi", "any", "per", "par", "on", "in")

    private fun tokens(s: String): List<String> =
        Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase()).map { it.value }.filter { it !in NOISE && (it.length > 1 || it[0].isDigit()) }.toList()

    /** 0..100: how much of what was asked appears in this result row. Close spellings (vaste/vaaste) count partly. */
    fun relevance(query: String, row: String): Int {
        val q = tokens(query)
        if (q.isEmpty()) return 100
        val rowLow = row.lowercase()
        val rt = tokens(row)
        var pts = 0
        for (w in q) {
            pts += when {
                rowLow.contains(w) -> 3
                w.length >= 4 && rt.any { it.length >= 3 && Fuzzy.lev(w, it) <= (if (w.length >= 7) 2 else 1) } -> 2
                else -> 0
            }
        }
        return pts * 100 / (3 * q.size)
    }

    fun playMatchingSongOnScreen(query: String): String {
        val access = acc ?: return "Screen ke results padh nahi paya. Maine kuch tap nahi kiya."
        if (access.currentPackage() !in setOf("com.google.android.youtube", "com.google.android.apps.youtube.music"))
            return "YouTube ya YouTube Music ki results screen saamne nahi hai. Maine kuch tap nahi kiya."
        fun normalize(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        val title = normalize(query)
        if (title.isBlank()) return "Gaane ka naam clear nahi tha. Maine kuch tap nahi kiya."
        val hit = access.clickBest(100) { row, _ ->
            val label = normalize(row.substringBefore(" | "))
            if (label == title && !Regex("(?i)\\b(sponsored|advertisement)\\b").containsMatchIn(row)) 100 else -1
        }
        return if (hit != null) "'$query' ka matching result tap kiya. Playback verify nahi hua."
            else "Screen par '$query' ka exact title match nahi mila. Maine koi doosra gaana tap nahi kiya."
    }

    private val TAP_NUMS = mapOf("ek" to 1, "one" to 1, "do" to 2, "two" to 2, "teen" to 3, "three" to 3, "char" to 4, "chaar" to 4, "four" to 4, "paanch" to 5, "panch" to 5, "five" to 5,
        "chhe" to 6, "six" to 6, "saat" to 7, "seven" to 7, "aath" to 8, "eight" to 8, "nau" to 9, "nine" to 9, "das" to 10, "ten" to 10)

    /** "x button par 5 baar tap kar", "triple tap", "screen par double tap": several taps at one place. Returns null when the sentence is not a multi-tap command. */
    fun multiTap(raw: String): String? {
        val t = raw.lowercase().replace(Regex("[,.!?]"), " ").replace(Regex("\\s+"), " ").trim()
        if (!Regex("\\b(tap|taps|click|dabao|daba|dabana|dabaye|press|touch)\\b").containsMatchIn(t)) return null
        var times = 0; var rest = t
        Regex("\\b(double|dabal)\\s*(tap|click)?").find(rest)?.let { times = 2; rest = rest.replace(it.value, " ") }
        Regex("\\btriple\\s*(tap|click)?").find(rest)?.let { times = 3; rest = rest.replace(it.value, " ") }
        Regex("\\b(\\d{1,3}|ek|do|teen|char|chaar|paanch|panch|chhe|saat|aath|nau|das|one|two|three|four|five|six|seven|eight|nine|ten)\\s*(baar|bar|vaar|times|time|dafa|bara)\\b").find(rest)?.let {
            times = it.groupValues[1].toIntOrNull() ?: TAP_NUMS[it.groupValues[1]] ?: 0; rest = rest.replace(it.value, " ")
        }
        if (times < 2) return null
        val noise = setOf("tap", "taps", "click", "dabao", "daba", "dabana", "dabaye", "press", "touch", "kar", "karo", "kardo", "kr", "do", "de", "dena", "please", "plz", "jarvis", "par", "per", "pe", "on", "ko", "the", "a",
            "button", "box", "text", "icon", "ka", "ki", "ke", "is", "iss", "isko", "ise", "yahan", "yaha", "here", "at", "aur", "bhi", "phir", "fir", "tum", "big", "boss")
        val words = rest.split(" ").filter { it.isNotBlank() }
        val target = words.filter { it !in noise && it != "screen" }.joinToString(" ")
        val screenOnly = words.contains("screen")
        val a = acc ?: return "Multi-tap ke liye Accessibility on karni hogi."
        if (GameAgent.isBlocked(a.foregroundPkg(), "")) return "Ye payment ya banking app lag raha hai, isliye maine kuch tap nahi kiya."
        val n = times.coerceAtMost(50)
        val dm = ctx.resources.displayMetrics
        if (target.isBlank()) {
            if (!screenOnly) return "Kis button, box ya text par $n baar tap karun? Uska naam bolo, ya 'screen par' bolo."
            val sent = a.multiTapAt(dm.widthPixels / 2f, dm.heightPixels / 2f, n)
            return "Screen ke beech mein $sent baar tap bheje. Screen par asar verify nahi hua."
        }
        val m = a.bestMatch(target) ?: return "Screen par '$target' nahi mila. Maine kuch tap nahi kiya."
        val b = android.graphics.Rect(); m.node.getBoundsInScreen(b)
        if (b.width() <= 2 || b.height() <= 2 || b.centerX() !in 0..dm.widthPixels || b.centerY() !in 0..dm.heightPixels) return "'${m.label}' screen ke bahar hai. Maine kuch tap nahi kiya."
        val sent = a.multiTapAt(b.exactCenterX(), b.exactCenterY(), n)
        return if (sent == n) "'${m.label}' par $sent baar tap bheje. Screen par asar verify nahi hua." else "'${m.label}' par $n mein se $sent tap hi ja paye."
    }

    fun playYoutube(q: String): String {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)))
        if (ctx.packageManager.getLaunchIntentForPackage("com.google.android.youtube") != null) i.setPackage("com.google.android.youtube")
        if (!launch(i)) return "YouTube nahi khula."
        val a = acc ?: return "YouTube par '$q' ke results khol diye. Auto-play ke liye Accessibility on karein."
        val dm = ctx.resources.displayMetrics
        val dur = Regex("\\d+ (minute|second|hour|मिनट|सेकंड|घंटे)|\\d+:\\d{2}")
        for (attempt in 1..30) {
            Thread.sleep(300)
            if (a.currentPackage() != "com.google.android.youtube") continue
            val hit = a.clickBest(60) { row, r ->
                val low = row.lowercase()
                if (r.top < dm.heightPixels * 0.12f || low.contains("shorts") || low.contains("sponsored") || Regex("\\bad\\b").containsMatchIn(low) || !dur.containsMatchIn(low)) -1
                else relevance(q, row)
            }
            if (hit != null) return "YouTube par '$q' se sabse milta video tap kiya: ${hit.substringBefore(" | ").take(70)}. Playback verify nahi hua."
            if (attempt % 8 == 0) a.scroll("down")
        }
        return "YouTube par '$q' ke results khule hain, lekin koi video aapki baat se theek match nahi hua, isliye kuch nahi chalaya."
    }

    fun playMusic(q: String): String {
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .putExtra(android.app.SearchManager.QUERY, q)
        val pkgs = listOf("com.spotify.music", "com.google.android.apps.youtube.music", "com.jio.media.jiobeats", "com.gaana")
        for (p in pkgs) {
            if (p == "com.google.android.apps.youtube.music" && ctx.packageManager.getLaunchIntentForPackage(p) != null) return playInYtMusic(q)
            if (ctx.packageManager.getLaunchIntentForPackage(p) != null) {
                i.setPackage(p)
                if (launch(i)) return "'$q' chala raha hoon."
            }
        }
        return playYoutube("$q song")
    }

    fun media(action: String): String {
        val code = when (action) {
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Media: $action."
    }

    // ---------------- settings ----------------
    fun volume(stream: String, percent: Int?, action: String?, step: Int? = null): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val s = when (stream) { "ring" -> AudioManager.STREAM_RING; "alarm" -> AudioManager.STREAM_ALARM; "call" -> AudioManager.STREAM_VOICE_CALL; else -> AudioManager.STREAM_MUSIC }
        val max = am.getStreamMaxVolume(s)
        if (max <= 0) return "Is audio stream ka volume available nahi hai."
        if (step != null && step > max && step <= 100) return volume(stream, step, null, null)
        val min = if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(s) else 0
        val label = when (stream) { "ring" -> "Ringtone"; "alarm" -> "Alarm"; "call" -> "Call"; else -> "Media" }
        if (step != null && step !in min..max) return "$label volume ka step $min se $max tak boliye."
        val before = am.getStreamVolume(s)
        val target = step ?: percent?.let { ((it.coerceIn(0, 100) * max + 50) / 100).coerceIn(if (it > 0) maxOf(1, min) else min, max) } ?: when (action) {
            "up" -> (before + 1).coerceAtMost(max)
            "down" -> (before - 1).coerceAtLeast(min)
            "mute" -> min
            "max" -> max
            else -> null
        }
        var actual = before
        if (target != null) {
            if (am.isVolumeFixed) return "$label volume fixed hai. Ab $before/$max hai."
            try {
                if (target > min && am.isStreamMute(s)) {
                    am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0)
                }
                am.setStreamVolume(s, target, AudioManager.FLAG_SHOW_UI)
                for (poll in 1..10) {
                    Thread.sleep(120)
                    actual = am.getStreamVolume(s)
                    if (actual == target && (target <= min || !am.isStreamMute(s))) break
                }
                if (target > min && am.isStreamMute(s)) return "$label stream abhi bhi mute hai. Volume $actual/$max hai."
            } catch (_: SecurityException) { return "Android ne $label volume badalne ki permission nahi di." }
        }
        val why = if (target != null && actual != target) " Phone ne requested level confirm nahi kiya. Isi audio output par volume button se Media slider check kijiye." else ""
        val real = (actual * 100 + max / 2) / max
        if (action == "max" || action == "mute") return if (actual == target) "$label volume step $actual/$max hai." else "$label volume step $target par nahi gaya. Ab $actual/$max hai.$why"
        if (step != null) return if (actual == step) "$label volume step $actual/$max hai." else "$label volume step $step par nahi gaya. Ab $actual/$max hai.$why"
        if (target != null && target != actual) return "$label volume set nahi hua. Ab $real% hai.$why"
        return if (percent != null && real != percent) "$label volume $real% hai ($percent% ke sabse paas wala step)."
        else "$label volume ab $real% hai."
    }

    fun brightness(percent: Int): String {
        if (!Settings.System.canWrite(ctx)) {
            launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
            return "Brightness badalne ke liye 'Modify system settings' permission chahiye, maine settings khol di hai."
        }
        val cr = ctx.contentResolver
        if (percent < 0) {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            return "Auto brightness chalu kar di."
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (percent.coerceIn(1, 100) * 255 / 100))
        return "Brightness $percent% kar di."
    }

    @Volatile var torchOn = false

    fun torch(on: Boolean): String = try {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on)
        torchOn = on
        if (on) "Torch chalu." else "Torch band."
    } catch (e: Exception) { "Torch nahi chal payi: ${e.message}" }

    fun dnd(on: Boolean): String {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            return "Do Not Disturb ke liye permission chahiye, settings khol di hai. Wahan Jarvis ko allow karein."
        }
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return if (on) "Do Not Disturb chalu." else "Do Not Disturb band."
    }

    fun ringer(mode: String): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val desired = when (mode) {
            "silent" -> AudioManager.RINGER_MODE_SILENT
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        return try {
            am.ringerMode = desired
            if (am.ringerMode != desired) "Ringer mode badal nahi paya."
            else when (desired) {
                AudioManager.RINGER_MODE_VIBRATE -> "Vibrate mode on."
                AudioManager.RINGER_MODE_SILENT -> "Silent mode on."
                else -> "Ring mode on."
            }
        } catch (_: SecurityException) { "Ringer mode nahi badla. Do Not Disturb access check kijiye." }
    }

    /** Opens a settings panel and flips its first switch via accessibility. Falls back to just opening the panel. */
    fun toggleSwitch(page: String, on: Boolean, label: String): String {
        val a = acc
        val intent = when (page) {
            "wifi" -> Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "airplane" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "battery_saver" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            else -> return openSettings(page)
        }
        if (!launch(intent)) return "$label ki settings nahi khuli."
        if (a == null) return "$label panel khol diya. Switch khud dabane ke liye Accessibility on kijiye."
        val end = System.currentTimeMillis() + 3500
        while (System.currentTimeMillis() < end) {
            Thread.sleep(120)
            var seen = false; var already = false
            val clicked = a.clickFirstMatching { n ->
                if (!n.isCheckable || seen) false
                else { seen = true; if (n.isChecked == on) { already = true; false } else true }
            }
            if (clicked || already) {
                Thread.sleep(250); a.key("back")
                return if (already) "$label pehle se ${if (on) "chalu" else "band"} hai." else "$label ${if (on) "chalu" else "band"} kar diya."
            }
        }
        return "$label ka switch nahi mila, panel khula hai - khud dabaiye."
    }

    private class Tg(val label: String, val intents: List<Intent>, val names: List<String>, val tile: List<String>, val firstSwitch: Boolean)

    private fun toggleSpec(key: String): Tg? = when (key) {
        "wifi" -> Tg("WiFi", listOf(Intent(Settings.ACTION_WIFI_SETTINGS)), listOf("wi-fi", "wifi", "use wi-fi"), listOf("wi-fi", "wifi", "wlan"), true)
        "bluetooth" -> Tg("Bluetooth", listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)), listOf("bluetooth", "use bluetooth"), listOf("bluetooth"), true)
        "hotspot" -> Tg("Hotspot", listOf(Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings"),
            Intent("android.settings.TETHER_SETTINGS"), Intent(Settings.ACTION_WIRELESS_SETTINGS)),
            listOf("personal hotspot", "portable hotspot", "mobile hotspot", "wi-fi hotspot", "hotspot", "tethering", "portable wlan hotspot", "व्यक्तिगत हॉटस्पॉट", "हॉटस्पॉट"), listOf("hotspot", "personal hotspot", "mobile hotspot", "wlan hotspot", "हॉटस्पॉट"), true)
        "data_saver" -> Tg("Data saver", listOf(Intent().setClassName("com.android.settings", "com.android.settings.Settings\$DataSaverSummaryActivity"), Intent("android.settings.DATA_SAVER_SETTINGS"), Intent("android.settings.DATA_USAGE_SETTINGS"), Intent(Settings.ACTION_WIRELESS_SETTINGS)),
            listOf("data saver", "data saving", "smart data saver", "use data saver", "data saving mode", "डेटा सेवर", "डेटा बचत"), listOf("data saver", "data saving", "डेटा सेवर", "डेटा बचत"), true)
        "mobile_data" -> Tg("Mobile data", listOf(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_DATA_ROAMING_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS)),
            listOf("mobile data", "cellular data", "mobile network", "data"), listOf("mobile data", "mobile network", "cellular data"), false)
        "airplane" -> Tg("Airplane mode", listOf(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)), listOf("airplane mode", "flight mode", "aeroplane mode", "airplane"), listOf("airplane mode", "flight mode", "aeroplane mode", "aeroplane", "airplane"), true)
        "location" -> Tg("Location", listOf(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)), listOf("use location", "location services", "location"), listOf("location"), true)
        "nfc" -> Tg("NFC", listOf(Intent(Settings.ACTION_NFC_SETTINGS)), listOf("nfc", "use nfc"), listOf("nfc"), true)
        "battery_saver" -> Tg("Battery saver", listOf(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)),
            listOf("use battery saver", "battery saver", "power saving", "power saver", "super power saving"), listOf("battery saver", "power saving", "super power saving"), true)
        "dark_mode" -> Tg("Dark mode", listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS)), listOf("dark mode", "dark theme", "dark"), listOf("dark theme", "dark mode"), false)
        "night_light" -> Tg("Eye comfort", listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS)),
            listOf("night light", "eye protection", "eye comfort", "night shield", "reading mode"), listOf("night light", "eye protection", "eye comfort", "night shield"), false)
        else -> null
    }

    /** Returns result code (1 changed, 2 already) + 10 if a sub page was entered, or 0. */
    private fun flipOnPage(a: JarvisAccessibility, spec: Tg, on: Boolean): Int {
        val start = System.currentTimeMillis()
        var tried = false
        while (System.currentTimeMillis() - start < 2600) {
            val r = a.flipSwitch(spec.names, on)
            if (r != 0) return r
            Thread.sleep(70)
            if (!tried && System.currentTimeMillis() - start > 900) {
                tried = true
                if (spec.names.any { a.clickText(it) }) {
                    Thread.sleep(500)
                    var r2 = a.flipSwitch(spec.names, on)
                    if (r2 != 0) return if (r2 < 0) r2 else r2 + 10
                    a.key("back")
                }
            }
        }
        return 0
    }

    private fun settingsTopLabels(a: JarvisAccessibility): String =
        try { a.readScreen().lines().map { it.replace(Regex("^\\[\\d+]\\s*"), "").substringBefore(" @").trim() }.filter { it.length in 2..28 }.distinct().take(12).joinToString(", ") } catch (_: Exception) { "" }

    /** After a settings change, go back to the app the user was in. */
    private fun returnTo(a: JarvisAccessibility, prev: String) {
        if (prev == "unknown" || prev.contains("settings", true) || prev.contains("systemui", true)) return
        repeat(4) {
            val cur = a.currentPackage()
            if (cur == prev) return
            if (!cur.contains("settings", true) && !cur.contains("systemui", true)) return@repeat
            a.key("back"); Thread.sleep(160)
        }
        if (a.currentPackage() == prev) return
        val li = ctx.packageManager.getLaunchIntentForPackage(prev)
        if (li != null && !prev.contains("launcher", true) && !prev.contains("home", true)) launch(li) else a.key("home")
    }

    private fun leaveSettings(a: JarvisAccessibility) {
        repeat(4) {
            a.key("back")
            Thread.sleep(120)
            if (!a.currentPackage().contains("settings", true)) return
        }
    }

    private fun searchFlip(a: JarvisAccessibility, spec: Tg, on: Boolean, query: String): Int {
        if (!launch(Intent(Settings.ACTION_SETTINGS))) return 0
        Thread.sleep(800)
        val opened = listOf("search settings", "search", "settings search", "सेटिंग खोजें", "खोजें").any { a.clickTextSmart(it) }
        if (!opened) return 0
        Thread.sleep(500)
        if (!a.typeText(query)) return 0
        Thread.sleep(1000)
        val clicked = spec.names.any { a.clickTextSmart(it) }
        if (!clicked) { leaveSettings(a); return 0 }
        Thread.sleep(900)
        var r = a.flipSwitch(spec.names, on)
        if (r == 0 && spec.firstSwitch && spec.names.any { a.readScreen().contains(it, true) }) r = a.flipFirstSwitch(on)
        if (r != 0) { Thread.sleep(150); leaveSettings(a) } else leaveSettings(a)
        return r
    }

    fun setToggle(key: String, on: Boolean): String {
        val word = if (on) "chalu" else "band"
        if (key == "auto_rotate") {
            if (!Settings.System.canWrite(ctx)) {
                launch(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                return "Auto-rotate ke liye 'Modify system settings' permission chahiye, settings khol di hai."
            }
            Settings.System.putInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (on) 1 else 0)
            return "Auto-rotate $word kar diya."
        }
        val spec = toggleSpec(key) ?: return openSettings(key)
        val a = acc
        val prev = a?.currentPackage() ?: "unknown"
        fun dataSaverOff(): Boolean = key == "data_saver" && !on && try {
            val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
            cm != null && cm.isActiveNetworkMetered &&
                cm.restrictBackgroundStatus == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED
        } catch (_: Exception) { false }
        if (dataSaverOff()) return "Data saver pehle se band hai."
        fun done(code: Int): String {
            if (code < 0) return "${spec.label} ka $word hona verify nahi hua."
            val ok = code % 10
            return if (ok == 2) "${spec.label} pehle se $word hai." else "${spec.label} $word kar diya."
        }
        if (a == null) {
            for (i in spec.intents) if (launch(i)) break
            return "${spec.label} ki settings khol di hain. Khud switch dabane ke liye Accessibility (Jarvis Control) on kijiye."
        }
        fun quickToggle(): Int {
            if (!a.key("quick_settings")) return 0
            var r = a.flipSwitch(spec.tile, on)
            if (r == 0) { Thread.sleep(80); r = a.flipSwitch(spec.tile, on) }
            if (r == 0) { a.swipe("down"); r = a.flipSwitch(spec.tile, on) }
            if (r == 0) { a.swipe("left"); r = a.flipSwitch(spec.tile, on) }
            a.key("back")
            return r
        }
        run {
            val r = quickToggle()
            if (r != 0) { if (r > 0) returnTo(a, prev); return if (r < 0 && dataSaverOff()) done(1) else done(r) }
        }
        if (key == "data_saver") {
            val opened = spec.intents.take(2).any { launch(it) }
            if (!opened) return "Data Saver ka direct page nahi khul paya. Koi switch nahi dabaya."
            if (a == null) return "Data Saver ka page khola. Switch chalane ke liye Jarvis Accessibility on kijiye."
            val dsr = a.setDataSaverVerified(on)
            if (dsr == 1 || dsr == 2) { Thread.sleep(150); leaveSettings(a); returnTo(a, prev) }
            return when (dsr) {
                2 -> "Data saver pehle se $word hai."
                1 -> "Data saver $word kar diya."
                0 -> "Data Saver ka switch pakka nahi mila. Koi switch nahi dabaya."
                -2 -> "Data Saver ka switch mila, lekin Vivo ne click accept nahi kiya. Page khula hai."
                else -> "Data Saver ka click accept hua, lekin switch ka $word hona verify nahi hua. Page khula hai; switch ya confirmation dekhiye."
            }
        }

        for (i in spec.intents) {
            if (!launch(i)) continue
            val code = flipOnPage(a, spec, on)
            if (code < 0) return if (dataSaverOff()) done(1) else done(code)
            if (code != 0) {
                Thread.sleep(100)
                a.key("back")
                if (code >= 10) { Thread.sleep(200); a.key("back") }
                returnTo(a, prev)
                return done(code)
            }
        }
        if (false) {
            val r = quickToggle()
            if (r != 0) return done(r)
        }
        val sr = searchFlip(a, spec, on, spec.names.first())
        if (sr != 0) { returnTo(a, prev); return done(sr) }
        for (i in spec.intents) if (launch(i)) break
        var waited = 0
        while (waited < 3000 && !a.currentPackage().contains("settings", true)) { Thread.sleep(250); waited += 250 }
        Thread.sleep(800)
        if (a.pageHas(spec.names.first())) {
            var r = a.flipSwitch(spec.names, on)
            if (r == 0) r = a.tapRowSwitch(spec.names, on)
            if (r == 0) r = a.flipFirstSwitch(on)
            if (r != 0) { Thread.sleep(200); leaveSettings(a); returnTo(a, prev); return done(r) }
        }
        val seen = settingsTopLabels(a)
        return "${spec.label} ka switch mujhe nahi mila." + (if (seen.isNotBlank()) " Screen par ye dikha: $seen." else "") + " Settings khol di hain, wahan se dabaiye."
    }

    fun openSettings(page: String): String {
        val action = when (page) {
            "wifi" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "internet", "mobile_data" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_DATA_ROAMING_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "hotspot", "airplane" -> Settings.ACTION_WIRELESS_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "date" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "volume_panel" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return if (launch(Intent(action))) "$page settings khol di." else "Settings nahi khuli."
    }

    // ---------------- time / alarms ----------------
    fun alarm(hour: Int, minute: Int, label: String?, daily: Boolean = false, days: List<Int> = emptyList()): String {
        if (hour !in 0..23 || minute !in 0..59) return "Alarm ka sahi time boliye."
        val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val repeatDays = if (days.isNotEmpty()) days else if (daily) (1..7).toList() else emptyList()
        if (repeatDays.isNotEmpty()) i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(repeatDays))
        if (!label.isNullOrBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        if (!launch(i)) return "Alarm nahi lag paya."
        val time = String.format(Locale.US, "%02d:%02d", hour, minute)
        val names = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val repeat = if (repeatDays.size == 7) "saaton din" else repeatDays.joinToString(" aur ") { names[it - 1] }
        return if (repeatDays.isEmpty()) "$time ka alarm Clock ko bheja." else "$time ka alarm sirf $repeat repeat karne ke liye Clock ko bheja."
    }

    fun timer(seconds: Int, label: String?): String {
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!label.isNullOrBlank()) i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return if (launch(i)) "${seconds / 60} minute ${seconds % 60} second ka timer shuru." else "Timer nahi lag paya."
    }

    private fun openRecentsFast(a: JarvisAccessibility): Boolean {
        val before = a.currentPackage()
        if (!a.key("recents")) return false
        val until = android.os.SystemClock.elapsedRealtime() + 320
        while (android.os.SystemClock.elapsedRealtime() < until) {
            val current = a.currentPackage()
            if (current != "unknown" && current != before) return true
            Thread.sleep(20)
        }
        return a.currentPackage() != before
    }

    fun closeCurrentApp(): String {
        lastClosed = if ("closeCurrentApp" == "closeAllApps") "saari apps" else lastClosed

        val a = acc ?: return "Is kaam ke liye Accessibility on kijiye."
        if (!openRecentsFast(a)) {
            a.key("home")
            return "App ko safe tareeke se background mein bhej diya; Recents screen nahi khuli."
        }
        val dm = ctx.resources.displayMetrics
        val p = android.graphics.Path().apply { moveTo(dm.widthPixels / 2f, dm.heightPixels * 0.55f); lineTo(dm.widthPixels / 2f, dm.heightPixels * 0.08f) }
        val ok = a.gesture(p, 160)
        a.key("home")
        return if (ok) "App band kar di." else "App ko background mein bhej diya."
    }

    fun closeAllApps(): String {
        lastClosed = if ("closeAllApps" == "closeAllApps") "saari apps" else lastClosed

        val a = acc ?: return "Is kaam ke liye Accessibility on kijiye."
        if (!openRecentsFast(a)) {
            a.key("home")
            return "Recents screen nahi khuli; apps ko clear nahi kiya."
        }
        val labels = listOf("Clear all", "Close all", "Clear All", "Close All", "Clean up", "Clean all", "Clear", "Clean", "सभी साफ़ करें", "सभी बंद करें", "सभी हटाएं", "साफ़ करें")
        var ok = labels.any { a.clickText(it) }
        if (!ok) ok = a.clickFirstMatching { n ->
            val id = n.viewIdResourceName.orEmpty().lowercase()
            n.isVisibleToUser && (id.contains("clear_all") || id.contains("clearall") || id.contains("close_all") || id.contains("dismiss_all") || id.contains("delete_all") || id.contains("clean") || id.contains("btn_clear"))
        }
        var swiped = 0
        if (!ok) {
            // no "clear all" button on this phone: dismiss the cards one by one by swiping them up until nothing changes
            val dm = ctx.resources.displayMetrics
            var same = 0; var last = a.readScreen().hashCode()
            while (swiped < 20 && same < 2) {
                val p = android.graphics.Path().apply { moveTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.62f); lineTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.10f) }
                a.gesture(p, 150); swiped++
                Thread.sleep(330)
                val sig = a.readScreen().hashCode()
                if (sig == last) same++ else { same = 0; last = sig }
            }
            ok = swiped > 0
        }
        Thread.sleep(200); a.key("home")
        return if (!ok) "Recents opened, but I could not clear the apps." else if (swiped > 0) "Recent apps cleared." else "Saari apps band kar di."
    }

    fun forceStop(name: String): String {
        val app = findApp(name) ?: return "'$name' naam ka app nahi mila."
        val a = acc ?: return "Is kaam ke liye Accessibility on kijiye."
        if (!launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))) return "${app.label} ki settings nahi khuli."
        val stop = listOf("Force stop", "Force Stop", "FORCE STOP", "जबरदस्ती रोकें", "ज़बरदस्ती रोकें", "जबरन रोकें", "Force close")
        var end = System.currentTimeMillis() + 4000
        var tapped = false
        while (System.currentTimeMillis() < end && !tapped) { Thread.sleep(200); tapped = stop.any { a.clickText(it) } }
        if (!tapped) return "${app.label} ki Force stop button nahi mili."
        Thread.sleep(400)
        val confirm = listOf("OK", "Ok", "ठीक है") + stop
        end = System.currentTimeMillis() + 2500
        var done = false
        while (System.currentTimeMillis() < end && !done) { Thread.sleep(200); done = confirm.any { a.clickText(it) } }
        Thread.sleep(200); a.key("home")
        return "${app.label} band kar di."
    }

    fun battery(): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Battery $pct% hai${if (bm.isCharging) ", charging chal rahi hai" else ""}."
    }
    fun clock(): String = "Abhi " + SimpleDateFormat("h:mm a", Locale("en", "IN")).format(Date()) + " baje hain."
    fun dateToday(): String = "Aaj " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("en", "IN")).format(Date()) + " hai."

    /** Opens YT Music search and taps the first real result so the song actually plays. */
    fun playInYtMusic(q: String): String {
        val pkg = "com.google.android.apps.youtube.music"
        if (ctx.packageManager.getLaunchIntentForPackage(pkg) == null) return playYoutube("$q song")
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(q))).setPackage(pkg)
        if (!launch(i)) return "YT Music nahi khula."
        val a = acc ?: return "YT Music par '$q' search khol diya. Gaana khud chalane ke liye Accessibility on kijiye."
        val skip = setOf("songs", "song", "videos", "video", "albums", "artists", "playlists", "podcasts", "episodes", "profiles", "top result",
            "featured playlists", "community playlists", "all", "search", "more", "show all", "library", "home", "explore", "samples", "cast")
        val dm = ctx.resources.displayMetrics
        for (attempt in 1..32) {
            Thread.sleep(300)
            if (a.currentPackage() != "com.google.android.apps.youtube.music") continue
            val hit = a.clickBest(60) { row, r ->
                val low = row.lowercase().trim()
                if (low in skip || r.top < dm.heightPixels * 0.22f || r.bottom > dm.heightPixels * 0.92f) -1 else relevance(q, row)
            }
            if (hit != null) return "YT Music par '$q' se sabse milta result tap kiya: ${hit.substringBefore(" | ").take(70)}. Playback verify nahi hua."
            if (attempt % 8 == 0) a.scroll("down")
        }
        return "YT Music par '$q' ke results khule hain, lekin koi gaana aapki baat se theek match nahi hua, isliye kuch nahi chalaya."
    }

    fun status(): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "internet nahi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "connected"
        }
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale("en", "IN")).format(Date())
        return "Samay: $now. Battery: $pct%${if (charging) " (charging)" else ""}. Network: $net. Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}."
    }

    // ---------------- communication ----------------
    private val NUM_WORDS = mapOf("zero" to "0", "shunya" to "0", "शून्य" to "0", "one" to "1", "ek" to "1", "एक" to "1", "two" to "2", "do" to "2", "दो" to "2",
        "three" to "3", "teen" to "3", "तीन" to "3", "four" to "4", "char" to "4", "chaar" to "4", "चार" to "4", "five" to "5", "paanch" to "5", "panch" to "5",
        "पांच" to "5", "पाँच" to "5", "six" to "6", "chhe" to "6", "chhah" to "6", "che" to "6", "छह" to "6", "छः" to "6", "seven" to "7", "saat" to "7", "सात" to "7",
        "eight" to "8", "aath" to "8", "आठ" to "8", "nine" to "9", "nau" to "9", "नौ" to "9")

    fun spokenNumber(text: String): String? {
        val x = text.lowercase().replace(Regex("\\b(kar do|kar de|laga do|laga de|karo|lagao|please|plz|number|ko|par|pe|on)\\b"), " ")
        val tokens = x.split(Regex("[\\s,.\\-()]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val sb = StringBuilder(); var rep = 1
        for (tk in tokens) {
            when {
                tk == "double" || tk == "dabal" -> rep = 2
                tk == "triple" -> rep = 3
                tk.all { it.isDigit() || it == '+' || it == '#' || it == '*' } -> {
                    sb.append(tk.map { c -> if (c.isDigit()) '0' + Character.digit(c, 10) else c }.joinToString("").repeat(rep)); rep = 1
                }
                NUM_WORDS[tk] != null -> { sb.append(NUM_WORDS[tk]!!.repeat(rep)); rep = 1 }
                else -> return null
            }
        }
        val out = sb.toString()
        return if (out.count { it.isDigit() } >= 3 || ((out.startsWith("*") || out.startsWith("#")) && out.length >= 3)) out else null
    }

    fun dial(num: String): String {
        val uri = Uri.fromParts("tel", num, null)
        if (has(Manifest.permission.CALL_PHONE) && launch(Intent(Intent.ACTION_CALL, uri))) return "$num par call laga raha hoon."
        return if (launch(Intent(Intent.ACTION_DIAL, uri))) "$num dial pad par khol diya, hara call button dabaiye." else "Call nahi lag payi."
    }

    fun closeNamedApp(name: String): String {
        lastClosed = if ("closeNamedApp" == "closeAllApps") "saari apps" else lastClosed

        val app = findApp(name) ?: return "'$name' naam ka app nahi mila."
        if (acc?.currentPackage() == app.pkg) return closeCurrentApp()
        return try {
            ctx.getSystemService(android.app.ActivityManager::class.java).killBackgroundProcesses(app.pkg)
            "${app.label} background se band kar di."
        } catch (e: Exception) { "${app.label} band nahi ho payi." }
    }

    private val NAME_FILL = setOf("to", "tu", "tum", "tera", "ko", "ka", "ki", "ke", "ek", "a", "the", "please", "plz", "pls", "jarvis", "call", "phone", "dial", "kar", "karo", "do", "de", "dena", "par", "pe", "se", "number", "no")

    /** Speech often adds small words ("call TU Mukesh", "call TO Bhupendra"); only the real name should be searched. */
    fun cleanContactName(s: String): String {
        var toks = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        while (toks.size > 1 && toks.first().lowercase().trim('.', ',', '-') in NAME_FILL) toks = toks.drop(1)
        while (toks.size > 1 && toks.last().lowercase().trim('.', ',', '-') in NAME_FILL) toks = toks.dropLast(1)
        return toks.joinToString(" ")
    }

    private class AmbiguousContact(val names: List<String> = emptyList()) : Exception(
        if (names.isEmpty()) "Ek se zyada contact mile. Poora naam ya number batayein."
        else "Ek se zyada contact mile: " + names.distinct().take(6).joinToString(", ") + ". Poora naam ya number batayein."
    )

    /** "call X in hindi" / "english mein" picks which script to look in. Returns the name without the hint and "hi"/"en"/null. */
    fun splitLang(raw: String): Pair<String, String?> {
        val m = Regex("(?i)\\s+(?:in|mein|me|में)?\\s*(hindi|हिंदी|हिन्दी|english|अंग्रेजी|angrezi)\\s*$").find(raw.trim())
            ?: return raw.trim() to null
        val lang = m.groupValues[1].lowercase()
        val hi = lang.startsWith("h") || lang.startsWith("हिं") || lang.startsWith("हिन्")
        val name = raw.trim().substring(0, m.range.first).trim().trim(',', '.')
        if (name.length < 2) return raw.trim() to null
        return name to if (hi) "hi" else "en"
    }

    private fun devanagari(s: String) = s.any { it in '\u0900'..'\u097F' }

    fun lookupNumber(nameOrNumber: String, lang: String? = null): Pair<String, String>? {
        spokenNumber(nameOrNumber)?.let { if (it.count { c -> c.isDigit() } >= 6) return nameOrNumber to it }
        val digits = nameOrNumber.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 6) return nameOrNumber to digits
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        val q = cleanContactName(nameOrNumber)
        if (q.length < 2) return null
        val cr = ctx.contentResolver
        val proj = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        val col = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        fun query(sel: String?, args: Array<String>?, limit: Int): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            try { cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, sel, args, null)?.use { c -> while (c.moveToNext() && out.size < limit) out.add((c.getString(0) ?: "") to (c.getString(1) ?: "")) } } catch (_: Exception) { }
            return out
        }
        fun keys(n: String) = n.trim().split(Regex("\\s+")).map { Phonetic.key(it) }.filter { it.isNotEmpty() }
        val qk = keys(q)
        if (qk.isEmpty()) return null
        var grouped = query(null, null, 8000).filter { it.first.isNotBlank() }.groupBy { it.first.trim() }
        if (lang == "hi") grouped = grouped.filter { (n, _) -> devanagari(n) || keys(n) == qk }
        if (lang == "en") grouped = grouped.filter { (n, _) -> !devanagari(n) }
        fun pick(rows: List<Pair<String, String>>) = rows.firstOrNull { it.second.replace(" ", "").length >= 10 } ?: rows.first()
        // Only the complete saved name counts. "Bhupendra" never means "Bhupendra Kumar".
        val exact = grouped.filter { (n, _) -> keys(n) == qk }
        if (exact.size == 1) return pick(exact.values.first())
        if (exact.size > 1) throw AmbiguousContact(exact.keys.toList())
        return null
    }

    @Suppress("DEPRECATION")
    fun callActive(): Boolean {
        try {
            if (has(Manifest.permission.READ_PHONE_STATE)) {
                val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
                return tm.callState != android.telephony.TelephonyManager.CALL_STATE_IDLE
            }
        } catch (_: Exception) { }
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_RINGTONE
        } catch (_: Exception) { false }
    }

    fun endCall(): String {
        val a = acc
        val before = callActive()
        var apiTried = false
        if (Build.VERSION.SDK_INT >= 28 && ctx.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            apiTried = true
            val ok = try { (ctx.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).endCall() } catch (_: Exception) { false }
            if (ok) {
                for (w in 0 until 6) { Thread.sleep(300); if (!callActive()) return "Call kaat diya." }
            }
        }
        if (a != null) {
            val labels = listOf("end call", "hang up", "end", "decline", "reject", "call samapt", "कॉल समाप्त", "कॉल काटें", "disconnect")
            if (labels.any { a.clickTextSmart(it) }) {
                for (w in 0 until 6) { Thread.sleep(300); if (!callActive()) return "Call kaat diya." }
                return "End-call button dabaya, par call band hona verify nahi hua."
            }
        }
        if (!before && !apiTried) return "Abhi koi chalti call nahi dikh rahi."
        return if (apiTried) "Call kaatna verify nahi hua. Call screen khuli ho to Jarvis Accessibility on rakhiye."
        else "Call kaatne ke liye Setup mein Phone/Answer calls permission allow kijiye ya Accessibility on kijiye."
    }

    fun answerCall(): String {
        if (Build.VERSION.SDK_INT >= 26 && ctx.checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try {
                (ctx.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).acceptRingingCall()
                return "Call utha li."
            } catch (_: Exception) {}
        }
        val a = acc ?: return "Call uthane ke liye Setup mein Phone/Answer calls permission ya Accessibility allow kijiye."
        return if (listOf("answer", "accept", "call utha", "कॉल उठाएं").any { a.clickTextSmart(it) }) "Call uthane ka button dabaya." else "Call uthane ka button nahi mila."
    }

    fun copyText(text: String): String {
        if (text.isBlank()) return "Copy karne ke liye text batayiye."
        return try {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Jarvis", text))
            "Text copy kar diya."
        } catch (e: Exception) { "Copy nahi ho paya: ${e.message}" }
    }

    fun briefing(): String {
        val now = java.text.SimpleDateFormat("EEEE, d MMMM, h:mm a", Locale("en", "IN")).format(java.util.Date())
        return "Namaste Big Boss. Abhi $now hai. ${status()}"
    }

    /** Number from the incoming/outgoing call history when the name is not saved as a contact. */
    fun callLogNumber(name: String): Pair<String, String>? {
        if (!has(Manifest.permission.READ_CALL_LOG)) return null
        val q = cleanContactName(name)
        if (q.length < 2) return null
        val qk = q.split(Regex("\\s+")).map { Phonetic.key(it) }.filter { it.isNotEmpty() }
        if (qk.isEmpty()) return null
        val rows = ArrayList<Pair<String, String>>()
        try {
            ctx.contentResolver.query(
                android.provider.CallLog.Calls.CONTENT_URI,
                arrayOf(android.provider.CallLog.Calls.CACHED_NAME, android.provider.CallLog.Calls.NUMBER),
                null, null, android.provider.CallLog.Calls.DATE + " DESC"
            )?.use { c ->
                while (c.moveToNext() && rows.size < 400) {
                    val n = c.getString(0)?.trim().orEmpty()
                    val num = c.getString(1)?.trim().orEmpty()
                    if (n.isNotBlank() && num.isNotBlank()) rows.add(n to num)
                }
            }
        } catch (_: Exception) { }
        fun kk(n: String) = n.split(Regex("\\s+")).map { Phonetic.key(it) }.filter { it.isNotEmpty() }
        val exact = rows.filter { (n, _) -> kk(n) == qk }
        val hit = if (exact.isNotEmpty()) exact else rows.filter { (n, _) -> qk.all { k -> kk(n).any { it == k } } }
        val best = hit.groupBy { it.first }.maxByOrNull { it.value.size }?.value?.firstOrNull() ?: return null
        return best.first to best.second
    }

    /** Opens the Phone app's own search for a name; never dials something unverified. */
    fun searchInPhoneApp(name: String): Boolean {
        val dialer = try {
            val i = Intent(Intent.ACTION_DIAL); i.data = Uri.parse("tel:")
            ctx.packageManager.resolveActivity(i, 0)?.activityInfo?.packageName
        } catch (_: Exception) { null }
        if (dialer != null && launch(Intent(Intent.ACTION_SEARCH).setPackage(dialer).putExtra("query", name))) return true
        return launch(Intent(Intent.ACTION_SEARCH).putExtra(android.app.SearchManager.QUERY, name))
    }

    fun call(rawWho: String): String {
        val (who0, lang) = splitLang(rawWho)
        val who = who0
        if (who.lowercase().trim() in setOf("me", "mujhe", "मुझे", "mere", "mera", "myself", "khud")) return "Kisko call karna hai? Naam bataiye."
        val tk = Cancel.token()
        spokenNumber(who)?.let { return dial(it) }
        extractNumber(who)?.let { return dial(it) }
        if (tcAlias.containsMatchIn(who.lowercase())) return callViaTruecaller(who)
        var found = try { lookupNumber(who, lang) } catch (e: AmbiguousContact) { return e.message.orEmpty() }
        var source = "contacts"
        if (found == null) {
            found = try { callLogNumber(who) } catch (_: Exception) { null }
            if (found != null) source = "call log"
        }
        if (!Cancel.alive(tk)) return "Ruk gaya."
        if (found == null) {
            val name = cleanContactName(who)
            if (findApp("truecaller") != null && acc != null) return "Contacts mein '$name' nahi mila, Truecaller mein dhundh raha hoon. " + callViaTruecaller(name)
            if (searchInPhoneApp(name)) return "Contacts aur call log mein '$name' nahi mila. Phone app mein search khol diya hai."
            return if (!has(Manifest.permission.READ_CONTACTS)) "Contacts permission chahiye." else "Contacts aur call log mein '$name' nahi mila."
        }
        val (name, num) = found
        if (!has(Manifest.permission.CALL_PHONE)) {
            launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num"))); return "$name ka number dial pad par khol diya."
        }
        if (!Cancel.alive(tk)) return "Ruk gaya."
        val from = if (source == "call log") " (call log se)" else ""
        return if (launch(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(num))))) "$name$from ko call kar raha hoon." else "Call nahi lag payi."
    }

    fun clipboardText(): String? = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()?.ifEmpty { null }
    } catch (_: Exception) { null }

    fun sms(who: String, msg: String): String {
        val (name, num) = lookupNumber(who) ?: return "Contacts mein '$who' nahi mila."
        if (!has(Manifest.permission.SEND_SMS)) return "SMS bhejne ki permission nahi hai."
        return try {
            @Suppress("DEPRECATION") val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            sm.sendMultipartTextMessage(num, null, sm.divideMessage(msg), null, null)
            "$name ko SMS bhej diya."
        } catch (e: Exception) { "SMS nahi gaya: ${e.message}" }
    }

    fun whatsapp(who: String, msg: String): String {
        val (name, raw) = lookupNumber(who) ?: return "Contacts mein '$who' nahi mila."
        var num = raw.filter { it.isDigit() }
        if (num.length == 10) num = "91$num"
        if (num.startsWith("0") && num.length == 11) num = "91" + num.drop(1)
        val gen0 = Brain.abortGen
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$num&text=" + Uri.encode(msg)))
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null }
            ?: return "WhatsApp install nahi hai."
        i.setPackage(pkg)
        if (!launch(i)) return "WhatsApp nahi khula."
        val a = acc ?: return "$name ki WhatsApp chat mein message likh diya hai, bhejne ke liye Send dabayein (auto-send ke liye Accessibility on karein)."
        for (t in 0 until 8) {
            Thread.sleep(900)
            if (Brain.abortGen != gen0) return "Roka. Naya command aaya, isliye message nahi bheja."
            if (a.clickFirstMatching { n -> n.viewIdResourceName?.endsWith(":id/send") == true } ||
                a.clickFirstMatching { n -> n.contentDescription?.toString()?.lowercase() in setOf("send", "भेजें") }) return "$name ko WhatsApp message bhej diya."
        }
        return "WhatsApp chat khol di, lekin Send button nahi mila."
    }

    private fun newestImage(sinceSec: Long, screenshotOnly: Boolean): Uri? {
        val proj = if (Build.VERSION.SDK_INT >= 29)
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH)
        else arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME)
        return try {
            ctx.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, MediaStore.Images.Media.DATE_ADDED + " >= ?",
                arrayOf(sinceSec.toString()), MediaStore.Images.Media.DATE_ADDED + " DESC")?.use { c ->
                while (c.moveToNext()) {
                    val nm = (c.getString(1) ?: "").lowercase()
                    val path = if (proj.size > 2) (c.getString(2) ?: "").lowercase() else ""
                    val shot = nm.contains("screenshot") || nm.contains("screen_shot") || path.contains("screenshot")
                    if (shot == screenshotOnly || (!screenshotOnly && !shot))
                        return android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                }
                null
            }
        } catch (e: Exception) { null }
    }

    private fun uniqueShareNumber(name: String): String? {
        if (!has(Manifest.permission.READ_CONTACTS) || name.length !in 2..100) return null
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val cols = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        val exact = mutableSetOf<String>()
        val prefix = mutableSetOf<String>()
        return try {
            ctx.contentResolver.query(phone, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val label = c.getString(0)?.trim().orEmpty()
                    if (!label.equals(name, true) && !label.startsWith("$name ", true)) continue
                    val raw = c.getString(1).orEmpty()
                    val num = android.telephony.PhoneNumberUtils.formatNumberToE164(raw, "IN")?.removePrefix("+") ?: continue
                    if (label.equals(name, true)) exact.add(num) else prefix.add(num)
                }
            }
            (if (exact.isNotEmpty()) exact else prefix).singleOrNull()
        } catch (_: Exception) { null }
    }

    fun shareImage(app: String, who: String, what: String): String {
        val isShot = !Regex("photo|pic|image|tasveer|फोटो").containsMatchIn(what.lowercase())
        val thing = if (isShot) "Screenshot" else "Photo"
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (!has(perm)) return "$thing file dhundhne ke liye Photos permission chahiye. Jarvis app kholkar permission dijiye. Maine kuch nahi bheja."
        val a = acc ?: return "Accessibility on karein. Maine kuch nahi bheja."
        val info = if (app.isBlank()) null else (findApp(app) ?: return "'$app' naam ka app nahi mila. Maine kuch nahi bheja.")
        val startSec = System.currentTimeMillis() / 1000
        if (isShot && !a.key("screenshot")) return "Screenshot nahi le paya. Maine kuch nahi bheja."
        var uri: Uri? = null
        for (t in 0 until 12) {
            if (isShot) Thread.sleep(500)
            uri = newestImage(if (isShot) startSec else 0L, isShot)
            if (uri != null) break
            if (!isShot) break
        }
        if (uri == null) return "$thing ki file nahi mili, isliye kuch nahi bheja."
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri("jarvis", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (info == null) {
            val ch = Intent.createChooser(send, "Jarvis share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return if (launch(ch)) "$thing ke saath Share menu khol diya hai. Aap app chuniye; maine abhi kuch bheja nahi." else "Share menu nahi khula. Kuch nahi bheja."
        }
        val handles = ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("image/*").setPackage(info.pkg), 0).isNotEmpty()
        if (!handles) return "${info.label} image share nahi leta. Maine kuch nahi bheja."
        val jidUsed = info.pkg in setOf("com.whatsapp", "com.whatsapp.w4b") && who.isNotBlank() &&
            uniqueShareNumber(who)?.also { send.putExtra("jid", "$it@s.whatsapp.net") } != null
        send.setPackage(info.pkg)
        if (!launch(send)) return "${info.label} nahi khula. Jarvis ne kuch nahi bheja."
        if (who.isBlank()) return "$thing ${info.label} mein attach kar diya hai. Kisko bhejna hai aap chuniye; maine bheja nahi."
        val sendWords = setOf("send", "भेजें", "bhejo", "share", "post")
        fun clickSend(): Boolean = a.clickFirstMatching { n -> n.viewIdResourceName?.endsWith(":id/send") == true } ||
            a.clickFirstMatching { n -> ((n.contentDescription ?: n.text)?.toString()?.trim()?.lowercase()) in sendWords }
        var needPick = !jidUsed
        var clicks = 0
        var idle = 0
        for (t in 0 until 26) {
            Thread.sleep(1000)
            val scr = try { a.readScreen() } catch (_: Exception) { "" }
            val preview = scr.contains("caption", true)
            if (needPick && !preview) {
                if (a.clickTextSmart(who)) { needPick = false; idle = 0 }
                continue
            }
            if (clickSend()) {
                clicks++; idle = 0
                Thread.sleep(1200)
                if (preview || clicks >= (if (jidUsed) 1 else 2)) break
            } else {
                idle++
                if (jidUsed && clicks == 0 && idle >= 5) needPick = true
            }
        }
        if (clicks == 0) return "$thing ${info.label} mein attach hai, lekin '$who' chuni nahi ja saki ya Send button tak nahi pahunch saka. Maine bheja nahi hai."
        Thread.sleep(2500)
        val after = try { a.readScreen() } catch (_: Exception) { "" }
        val previewGone = !after.contains("caption", true)
        val nameShown = after.contains(who.trim().split(" ").first(), true)
        return if (previewGone && nameShown) "$thing $who ko ${info.label} par bhej diya."
        else if (previewGone) "Send dabaya (${info.label}); preview band ho gaya, par chat ka naam screen par nahi dikha. Pakka confirm nahi, chat check kijiye."
        else "Send dabaya, par preview abhi khula hai. Bheja nahi gaya ho sakta hai; check kijiye."
    }

    fun openVerifiedControl(instagram: Boolean, cancelled: () -> Boolean): String {
        val access = acc ?: return "Setup mein Jarvis Control on kijiye."
        val pkg = if (instagram) "com.instagram.android" else "com.truecaller"
        val name = if (instagram) "Instagram" else "Truecaller"
        val control = if (instagram) "search bar" else "dial pad"
        if (access.currentPackage() != pkg) {
            val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return "$name nahi mila."
            if (!launch(intent)) return "$name khol nahi paya."
        }
        fun verified(): Boolean = if (instagram) access.appSearchField(pkg) else
            (access.appLabels(pkg).toSet().intersect((0..9).map { it.toString() }.toSet()).size >= 8)
        val labels = if (instagram) setOf("search", "search and explore", "explore", "खोजें", "सर्च") else
            setOf("dial pad", "dialpad", "keypad", "open dial pad", "डायल पैड")
        val deadline = android.os.SystemClock.elapsedRealtime() + if (instagram) 30_000L else 8_000L
        var tapped = false
        var observed = false
        while (android.os.SystemClock.elapsedRealtime() < deadline && !cancelled()) {
            if (access.currentPackage() == pkg) {
                observed = true
                if (verified()) return "$name ka $control screen par dikh raha hai."
                if (!tapped) tapped = access.clickAppLabel(pkg, labels)
            }
            Thread.sleep(250)
        }
        if (cancelled()) return "Cancelled."
        if (instagram && !observed) return "Instagram ki screen 30 second mein saamne nahi aayi. Agar lock hai, khud unlock karke command dobara boliye."
        return "$name ka $control khulna verify nahi hua."
    }

    private val searchSkip = setOf("youtube", "yt music", "youtube music", "chrome", "browser", "google", "maps", "spotify")
    private val searchFiller = setOf("me", "mein", "mai", "main", "mey", "mei", "in", "on", "inside", "par", "per", "pe", "ko", "ka", "ki", "ke", "for", "search", "kar", "karo", "kardo", "kr", "do", "de", "dena", "khoj", "khojo", "dhund", "dhundo", "dhoondo", "find", "look", "up", "open", "kholo", "khol", "karna", "please", "jarvis", "app", "andar", "wahan", "में", "मैं", "पर", "पे", "को", "खोज", "सर्च", "कर", "करो")
    private val appAlias = mapOf("insta" to "instagram", "ig" to "instagram", "इंस्टाग्राम" to "instagram", "true caller" to "truecaller", "tru caller" to "truecaller",
        "ट्रूकॉलर" to "truecaller", "watsapp" to "whatsapp", "whats app" to "whatsapp", "व्हाट्सएप" to "whatsapp", "fb" to "facebook", "फेसबुक" to "facebook")

    fun parseAppSearch(text: String): Pair<AppInfo, String>? {
        var t = text.lowercase().replace(Regex("\\s+"), " ").trim()
        if (!Regex("\\b(search|khoj|khojo|dhund|dhundo|dhoondo|find)\\b|खोज|सर्च").containsMatchIn(t)) return null
        for ((k, v) in appAlias) t = t.replace(Regex("(^|\\s)" + Regex.escape(k) + "(?=\\s|$)"), "$1$v")
        val prep = "(?:me|mein|mai|main|mey|mei|par|per|pe|में|मैं|पर|पे)"
        val app = installedApps().filter { it.label.length >= 3 && it.label.lowercase() !in searchSkip }
            .sortedByDescending { it.label.length }
            .firstOrNull {
                val p = Regex.escape(it.label.lowercase())
                Regex("(^|\\s)$p\\s+$prep(\\s|$)|(^|\\s)(?:in|on|inside)\\s+$p(\\s|$)|(^|\\s)$p\\s+(?:search|khoj|khojo|dhund|dhundo|find)(\\s|$)").containsMatchIn(t)
            } ?: return null
        val label = app.label.lowercase().split(" ")
        val q = t.split(" ").filter { it !in label && it !in searchFiller }.joinToString(" ").trim()
        return if (q.isBlank()) null else app to q
    }

    fun extractNumber(text: String): String? {
        val m = Regex("\\+?\\d[\\d\\s\\-]{4,}\\d|\\+?\\d{6,}").find(text) ?: return null
        val s = m.value.filter { it.isDigit() || it == '+' }
        return if (s.count { it.isDigit() } >= 6) s else null
    }

    /** The installed app (other than basic system ones) whose name appears as a word in the sentence. */
    fun appMentioned(t: String): AppInfo? = installedApps()
        .filter { it.label.length >= 3 && it.label.lowercase() !in setOf("phone", "contacts", "messages", "settings", "camera", "clock", "files", "notes", "calendar") }
        .sortedByDescending { it.label.length }
        .firstOrNull { Regex("(^|\\s)" + Regex.escape(it.label.lowercase()) + "(\\s|$)").containsMatchIn(t) }

    fun mentionsOtherApp(t: String): Boolean = installedApps().any { a ->
        val l = a.label.lowercase()
        l.length >= 4 && l !in setOf("phone", "contacts", "messages") && Regex("(^|\\s)" + Regex.escape(l) + "(\\s|$)").containsMatchIn(t)
    }

    private val ctxFiller = setOf("ab", "ye", "yeh", "isko", "is", "ko", "me", "mein", "mai", "main", "par", "per", "pe", "search", "kar", "karo", "kardo", "kr", "de", "do", "dena", "please", "jarvis", "khoj", "khojo", "dhund", "dhundo", "ka", "ki", "ke", "for", "the", "in", "on", "it", "fir", "phir", "then")

    /** "search X" right after Jarvis opened an app that is still in front: search inside that app, not on Google. */
    fun contextSearch(text: String, cancelled: () -> Boolean): String? {
        val a = acc ?: return null
        val app = ActionLog.freshApp() ?: return null
        if (a.currentPackage() != app.pkg) return null
        val t = text.lowercase()
        if (t.contains("google") || !Regex("\\b(search|khoj|khojo|dhund|dhundo)\\b").containsMatchIn(t)) return null
        val q = t.split(Regex("\\s+")).filter { it.isNotBlank() && it !in ctxFiller }.joinToString(" ").trim()
        if (q.isBlank()) return null
        return typeSearchInApp(app, q, cancelled).second
    }

    fun searchInApp(app: AppInfo, query: String, cancelled: () -> Boolean): String = typeSearchInApp(app, query, cancelled).second

    fun typeSearchInApp(app: AppInfo, query: String, cancelled: () -> Boolean): Pair<Boolean, String> {
        val a = acc ?: return false to "Setup mein Jarvis Control on kijiye. Maine search nahi kiya."
        if (a.currentPackage() != app.pkg) {
            val i = ctx.packageManager.getLaunchIntentForPackage(app.pkg) ?: return false to "${app.label} khul nahi paya."
            if (!launch(i)) return false to "${app.label} khol nahi paya."
        }
        var until = android.os.SystemClock.elapsedRealtime() + 12_000L
        while (a.currentPackage() != app.pkg && android.os.SystemClock.elapsedRealtime() < until && !cancelled()) Thread.sleep(250)
        if (a.currentPackage() != app.pkg) return false to "${app.label} ki screen saamne nahi aayi. Maine search nahi kiya."
        Thread.sleep(900)
        until = android.os.SystemClock.elapsedRealtime() + 10_000L
        var tapped = false
        while (!a.editableVisible(app.pkg) && android.os.SystemClock.elapsedRealtime() < until && !cancelled()) {
            if (!tapped) tapped = a.clickAppContains(app.pkg, listOf("search", "खोज", "सर्च")) || a.tapVisibleText("Search")
            else if (a.clickAppContains(app.pkg, listOf("search", "खोज", "सर्च"))) Thread.sleep(500)
            Thread.sleep(500)
        }
        if (!a.editableVisible(app.pkg)) return false to "${app.label} mein search box nahi mila. Maine kuch type nahi kiya."
        if (!a.typeText(query)) return false to "${app.label} ke search box mein likh nahi paya."
        Thread.sleep(500)
        a.pressEnter()
        Thread.sleep(1800)
        val q = query.lowercase()
        val seen = a.appLabels(app.pkg).any { it.contains(q) } || a.readScreen().lowercase().contains(q)
        return if (seen) true to "${app.label} mein '$query' search kar diya; screen par dikh raha hai."
        else false to "${app.label} mein '$query' type karke Enter dabaya, par screen par result verify nahi hua."
    }

    private val tcAlias = Regex("\\b(true ?caller|tru ?caller)\\b|ट्रूकॉलर")
    private val callFiller = setOf("per", "par", "pe", "me", "mein", "mai", "on", "in", "se", "ka", "ki", "ke", "ko", "call", "kar", "karo", "kardo", "kr",
        "laga", "lagao", "lagado", "dial", "search", "number", "phone", "please", "jarvis", "do", "de", "dena", "पर", "में", "को", "कर", "करो")

    /** Looks the name up in Truecaller, opens the top result that matches every word, reads its number and dials it. */
    fun callViaTruecaller(who: String, cancelled: () -> Boolean = { false }): String {
        val a = acc ?: return "Truecaller se dhundhne ke liye Setup mein Jarvis Control on kijiye."
        val app = findApp("truecaller") ?: return "Truecaller phone mein install nahi mila."
        val q = who.lowercase().replace(tcAlias, " ").split(Regex("\\s+")).filter { it.isNotBlank() && it !in callFiller }.joinToString(" ")
        if (q.isBlank()) return "Kisko call karna hai? Naam batayiye."
        val (ok, msg) = typeSearchInApp(app, q, cancelled)
        if (!ok) return "Truecaller mein '$q' search nahi ho paya: $msg"
        val tokens = q.split(" ")
        var opened = false
        val until = android.os.SystemClock.elapsedRealtime() + 7000L
        while (android.os.SystemClock.elapsedRealtime() < until && !cancelled()) {
            if (a.clickAppTextAll(app.pkg, tokens)) { opened = true; break }
            Thread.sleep(400)
        }
        if (!opened) return "Truecaller par '$q' se milta koi result nahi dikha. Maine call nahi lagayi."
        Thread.sleep(1300)
        val screen = a.appLabels(app.pkg)
        val number = screen.firstNotNullOfOrNull { l ->
            Regex("\\+?\\d[\\d\\s\\-]{8,}\\d").find(l)?.value?.filter { it.isDigit() || it == '+' }?.takeIf { it.count { c -> c.isDigit() } in 10..13 }
        }
        if (number != null) {
            val name = screen.firstOrNull { l -> tokens.all { it in l } }?.take(40) ?: q
            return "Truecaller par '$name' mila. " + dial(number)
        }
        if (a.clickAppLabel(app.pkg, setOf("call", "कॉल", "call now"))) { Thread.sleep(1200); return "Truecaller mein '$q' khola aur Call button daba diya (number screen par padh nahi paya)." }
        return "Truecaller mein '$q' khul gaya, par number ya Call button nahi mila. Maine call nahi lagayi."
    }

    fun dialInApp(app: String, number: String, press: Boolean): String {
        val a = acc ?: return "Accessibility on karein. Maine kuch nahi kiya."
        val num = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (num.isEmpty()) return "Number samajh nahi aaya. Maine kuch nahi kiya."
        val info = findApp(app) ?: return "'$app' naam ka app nahi mila."
        openApp(info.label)
        Thread.sleep(1600)
        val keys = listOf("1", "2", "3", "4", "5", "6")
        fun keypadUp(): Boolean = a.countExact(keys) >= 5 || a.ocr().count { it.text.trim() in keys } >= 4
        var tries = 0
        while (!keypadUp() && tries < 4) {
            tries++
            a.clickExact(listOf("dialpad", "keypad", "dial pad", "डायल पैड", "कीपैड")) ||
                a.tapVisibleText("Dialpad") || a.tapVisibleText("Keypad") || a.clickExact(listOf("phone", "dialer", "dial"))
            Thread.sleep(1300)
        }
        if (!keypadUp()) return "${info.label} mein dial pad nahi mila, isliye number nahi daala."
        var typed = ""
        for (ch in num) {
            val s = ch.toString()
            if (!(a.clickExact(listOf(s)) || a.tapVisibleText(s, true))) return "${info.label} mein '$s' key nahi dabaa paaya. Ab tak '$typed' dabaya. Call nahi lagayi."
            typed += s
            Thread.sleep(300)
        }
        Thread.sleep(500)
        val seen = a.screenHasNumber(num)
        val base = if (seen) "${info.label} dial pad par $num dikh raha hai." else "${info.label} mein keys dabayin, par screen par $num dikha nahi (pakka confirm nahi)."
        if (!press) return "$base Call nahi lagayi."
        val pressed = a.clickExact(listOf("call", "dial", "कॉल")) || a.tapVisibleText("Call")
        return if (pressed) "$base Call button dabaya; call lagi ya nahi ye verify nahi kiya." else "$base Call button nahi mila, call nahi lagayi."
    }

    fun navigate(dest: String, mode: String?): String {
        val m = when (mode) { "walk" -> "w"; "bike" -> "b"; else -> "d" }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(dest)}&mode=$m")).setPackage("com.google.android.apps.maps")
        if (launch(i)) return "$dest ke liye navigation shuru."
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(dest))))
        return "$dest map par khol diya."
    }

    fun cameraPhoto(front: Boolean): String {
        val latch = java.util.concurrent.CountDownLatch(1)
        CameraShotActivity.latch = latch
        CameraShotActivity.ok = false
        CameraShotActivity.result = ""
        if (!launch(Intent(ctx, CameraShotActivity::class.java).putExtra("front", front))) return "Photo ke liye camera screen nahi khuli."
        val done = try { latch.await(25, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { false }
        return if (done) CameraShotActivity.result else "Photo ka natija 25 second mein nahi mila, isliye photo save hona verify nahi hua."
    }

    private fun recNote() { try { ctx.startService(Intent(ctx, JarvisService::class.java).setAction("rec_note")) } catch (_: Exception) {} }

    fun startRecording(video: Boolean, front: Boolean): String {
        if (RecordState.active) return "Recording pehle se chal rahi hai. Rokne ke liye 'stop recording' boliye."
        val l = java.util.concurrent.CountDownLatch(1)
        RecordState.startLatch = l
        RecordState.ok = false
        RecordState.message = ""
        if (!launch(Intent(ctx, RecordActivity::class.java).putExtra("video", video).putExtra("front", front))) return "Recording screen nahi khuli."
        val done = try { l.await(30, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { false }
        if (done && RecordState.ok) recNote()
        return if (done) RecordState.message else "Recording shuru hui ya nahi, ye verify nahi hua."
    }

    fun stopRecording(): String {
        val m = RecordState.stop(ctx)
        recNote()
        return m
    }

    fun camera(video: Boolean, front: Boolean? = null, capture: Boolean = false): String {
        if (capture && video) return startRecording(true, front == true)
        if (capture && !video) return cameraPhoto(front == true)
        val i = Intent(when {
            capture && video -> MediaStore.ACTION_VIDEO_CAPTURE
            video -> MediaStore.INTENT_ACTION_VIDEO_CAMERA
            else -> MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        })
        if (front != null) {
            i.putExtra("android.intent.extra.USE_FRONT_CAMERA", front)
            i.putExtra("android.intent.extras.CAMERA_FACING", if (front) 1 else 0)
        }
        if (!launch(i)) return "Camera nahi khula."
        if (video && capture) return "Video camera khola. Recording shuru hona verify nahi hua."
        val a = acc
        if (front != null && a != null) {
            Thread.sleep(1200)
            val clicked = listOf("switch camera", "flip camera", "camera flip", "selfie", "front camera", "switch to front camera").any { a.clickTextSmart(it) }
            return if (clicked) "Camera khola aur lens switch button dabaya. Kaun sa lens khula, ye verify nahi hua."
            else "Camera khul gaya, lekin lens switch button nahi mila."
        }
        return "Camera khul gaya."
    }

    fun vivoAutostartIntent(): Intent? {
        val pm = ctx.packageManager
        val comps = listOf(
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity"),
        )
        for (c in comps) {
            val i = Intent().setComponent(c)
            if (pm.resolveActivity(i, 0) != null) return i
        }
        return null
    }
}