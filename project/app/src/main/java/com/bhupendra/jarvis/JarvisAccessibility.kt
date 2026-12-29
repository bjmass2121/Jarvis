package com.bhupendra.jarvis

import android.content.Context

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class JarvisAccessibility : AccessibilityService() {

    companion object {
        @Volatile var instance: JarvisAccessibility? = null
        val enabled get() = instance != null
    }

    private val hand by lazy { HandOverlay(this) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // Accessibility services start at boot, so use this to bring the voice service back.
        if (Prefs.serviceWanted) JarvisService.start(this)
    }

    // ---------- auto skip of skippable ads ----------
    private val skipHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastScan = 0L
    private var lastSkipClick = 0L
    private var scanPending = false
    private val skipIgnore = setOf("com.android.systemui", "com.vivo.launcher", "com.android.launcher", "com.google.android.inputmethod.latin", "com.iqoo.secure")
    private val adTextExact = Regex("^(skip\\s*(the\\s*)?ads?(\\s*[›>▶»]+)?|ads?\\s*skip|skip\\s*video|skip\\s*ad\\s*[›>▶»]+|विज्ञापन\\s*छोड़ें|विज्ञापन\\s*स्किप(\\s*करें)?|स्किप\\s*(ad|विज्ञापन))$")
    private val plainSkip = Regex("^(skip|स्किप|skip\\s*[›>▶»]+)$")
    private val adMarker = Regex("^ad$|^ad\\b|\\bad\\s*[·•|:]|\\bad\\s*\\d+\\s*(of|/)\\s*\\d+|advertisement|sponsored|विज्ञापन|ad will end|video will play after|your video will play|ads?\\s*by")
    private val adIdPattern = Regex("(?i)skip_?ad|skipad|ad_?skip|adskip")

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) AppKnowledge.scheduleLearn(this)
        if (event != null) {
            val now0 = android.os.SystemClock.elapsedRealtime()
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) lastClickedAt = now0
            else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) lastWindowAt = now0
        }
        if (event == null || !Prefs.autoSkipAds) return
        val t = event.eventType
        if (t != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && t != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg in skipIgnore) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastScan < 700) {
            if (!scanPending) { scanPending = true; skipHandler.postDelayed({ scanPending = false; if (Prefs.autoSkipAds) trySkipAd(false) }, 800) }
            return
        }
        lastScan = now
        trySkipAd(false)
    }

    /** Presses a visible, clickable "Skip ad" button. A plain "Skip" is pressed only when the same screen is clearly showing an ad. */
    fun trySkipAd(manual: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString() ?: return false
        if (pkg == packageName || pkg in skipIgnore) return false
        var strong: AccessibilityNodeInfo? = null
        var plain: AccessibilityNodeInfo? = null
        var adSeen = false
        walk(root) { n ->
            if (!n.isVisibleToUser) return@walk
            val labels = exactLabels(n)
            if (!adSeen && labels.any { adMarker.containsMatchIn(it) }) adSeen = true
            val clickable = n.isEnabled && (n.isClickable || n.parent?.isClickable == true)
            if (!clickable) return@walk
            val id = n.viewIdResourceName.orEmpty()
            if (strong == null && (adIdPattern.containsMatchIn(id) || labels.any { adTextExact.matches(it) })) strong = n
            if (plain == null && labels.any { plainSkip.matches(it) }) plain = n
        }
        val target = strong ?: if (adSeen || manual) plain else null
        if (target == null) return if (!manual) skipReelAd(root, pkg) else false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastSkipClick < 1500) return false
        val ok = clickNode(target)
        if (ok) { lastSkipClick = now; Prefs.skipCount = Prefs.skipCount + 1 }
        return ok
    }

    // ---------- reels / shorts helpers (auto reel mode and ad reels) ----------
    private val reelAdLabel = Regex("^(sponsored|ad|advertisement|promoted|\u0935\u093f\u091c\u094d\u091e\u093e\u092a\u0928|\u092a\u094d\u0930\u093e\u092f\u094b\u091c\u093f\u0924)(\\s*[\u00b7\u2022|].*)?$")
    private val reelIdHint = Regex("(?i)reel|clips|shorts?_|short_video")
    private val reelEndLabels = setOf(
        "replay", "replay video", "watch again", "watch this again", "play again",
        "video ended", "video has ended", "this video has ended", "video finished",
        "फिर से देखें", "दोबारा देखें", "वीडियो समाप्त", "वीडियो खत्म"
    )
    private val reelExplicitEndLabels = setOf("video ended", "video has ended", "this video has ended", "video finished", "वीडियो समाप्त", "वीडियो खत्म")
    private val reelEndLabelNorm = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val reelPkgs = setOf("com.instagram.android", "com.instagram.lite", "com.facebook.katana", "com.facebook.lite", "com.google.android.youtube", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "in.mohalla.sharechat", "com.snapchat.android")
    private var lastReelSkip = 0L

    /** A visible "Sponsored" / "Ad" label that sits in the video area (not in the top bar). */
    fun adOnScreen(): Boolean {
        val root = rootInActiveWindow ?: return false
        val h = resources.displayMetrics.heightPixels
        var found = false
        walk(root) { n ->
            if (found || !n.isVisibleToUser) return@walk
            if (exactLabels(n).any { reelAdLabel.matches(it) }) {
                val b = Rect(); n.getBoundsInScreen(b)
                if (b.centerY() > h * 0.12f && b.centerY() < h * 0.97f) found = true
            }
        }
        return found
    }

    /** A tiny fingerprint (64 bits) of the video area on screen. Used to see that a reel has started playing again from the beginning, which means it has finished. Needs Android 11+. */
    fun frameHash(): Long? {
        val bmp = screenshotBitmap() ?: return null
        return try {
            val w = bmp.width
            val h = bmp.height
            val left = (w * 0.05f).toInt()
            val top = (h * 0.15f).toInt()
            val cropW = (w * 0.9f).toInt().coerceAtLeast(9)
            val cropH = (h * 0.62f).toInt().coerceAtLeast(8)
            var hash = 0L; var bit = 0
            for (y in 0 until 8) for (x in 0 until 8) {
                val py = top + y * cropH / 8
                val ax = left + x * cropW / 9
                val bx = left + (x + 1) * cropW / 9
                val a = bmp.getPixel(ax.coerceAtMost(w - 1), py.coerceAtMost(h - 1))
                val b = bmp.getPixel(bx.coerceAtMost(w - 1), py.coerceAtMost(h - 1))
                val ga = android.graphics.Color.red(a) * 299 + android.graphics.Color.green(a) * 587 + android.graphics.Color.blue(a) * 114
                val gb = android.graphics.Color.red(b) * 299 + android.graphics.Color.green(b) * 587 + android.graphics.Color.blue(b) * 114
                if (ga > gb) hash = hash or (1L shl bit)
                bit++
            }
            hash
        } catch (_: Exception) { null } finally { try { bmp.recycle() } catch (_: Exception) { } }
    }

    /** Playback position of the video (0..1) from its progress bar, when the app shows one. */
    fun videoProgress(): Float? {
        val root = rootInActiveWindow ?: return null
        val sw = resources.displayMetrics.widthPixels
        var best: Float? = null; var bestW = 0
        walk(root) { n ->
            if (!n.isVisibleToUser) return@walk
            val ri = n.rangeInfo ?: return@walk
            val cls = n.className?.toString().orEmpty()
            if (!cls.contains("SeekBar") && !cls.contains("ProgressBar") && !cls.contains("Slider")) return@walk
            val b = Rect(); n.getBoundsInScreen(b)
            if (b.width() < sw * 0.4f) return@walk
            val span = ri.max - ri.min
            if (span <= 0f) return@walk
            if (b.width() > bestW) { bestW = b.width(); best = ((ri.current - ri.min) / span).coerceIn(0f, 1f) }
        }
        return best
    }

    /** A few reel players expose an explicit replay/end action even when they have no accessible progress bar. */
    fun videoEnded(): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString() ?: return false
        if (pkg !in reelPkgs) return false
        var ended = false
        walk(root) { n ->
            if (ended || !n.isVisibleToUser) return@walk
            val labels = exactLabels(n).map { reelEndLabelNorm.replace(it, " ").trim() }
            val cue = labels.any { it in reelEndLabels }
            if (!cue) return@walk
            val explicitEnd = labels.any { it in reelExplicitEndLabels }
            if (explicitEnd || n.isClickable || n.parent?.isClickable == true) ended = true
        }
        return ended
    }

    /** Ad reel in Instagram / Facebook / YouTube Shorts and similar: swipe to the next one (no skip button exists). */
    private fun skipReelAd(root: AccessibilityNodeInfo, pkg: String): Boolean {
        if (pkg !in reelPkgs || AutoMode.running()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastReelSkip < 3500) return false
        var reel = false
        walk(root) { n -> if (!reel && reelIdHint.containsMatchIn(n.viewIdResourceName.orEmpty())) reel = true }
        if (!reel || !adOnScreen()) return false
        lastReelSkip = now
        val ok = swipe("up")
        if (ok) Prefs.skipCount = Prefs.skipCount + 1
        return ok
    }

    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { instance = null; AutoMode.stop(); hand.remove(); return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; AutoMode.stop(); hand.remove(); super.onDestroy() }

    // ---------- helpers ----------
    /** Only the app window that is actually in front, so status bar and nav bar labels never get read as screen content. */
    private fun roots(): List<AccessibilityNodeInfo> {
        val list = ArrayList<AccessibilityNodeInfo>()
        try {
            val all = windows ?: emptyList()
            val active = all.filter { it.isActive && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            val app = all.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            (active.ifEmpty { app }).sortedByDescending { it.layer }.forEach { w -> w.root?.let { list += it } }
        } catch (_: Exception) {}
        if (list.isEmpty()) rootInActiveWindow?.let { list += it }
        return list
    }

    private fun dataSaverControl(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() != "com.android.settings") return null
        val titles = setOf("data saver", "data saving", "smart data saver", "data saving mode", "use data saver", "डेटा सेवर", "डेटा बचत")
        var namedPage = false
        val switches = ArrayList<AccessibilityNodeInfo>()
        walk(root) { n ->
            if (n.isVisibleToUser) {
                if (listOf(n.text, n.contentDescription).any { it?.toString()?.trim()?.lowercase() in titles }) namedPage = true
                if (n.isEnabled && n.isCheckable && n.className?.toString()?.endsWith("Switch") == true) switches.add(n)
            }
        }
        return if (namedPage) switches.singleOrNull() else null
    }

    fun setDataSaverVerified(want: Boolean): Int {
        repeat(12) {
            val node = dataSaverControl()
            if (node != null) {
                if (node.isChecked == want) return 2
                if (!node.isClickable || !node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    val live = dataSaverControl() ?: return -2
                    if (live.isChecked == want) return 1
                    val bounds = Rect()
                    live.getBoundsInScreen(bounds)
                    val windowBounds = Rect()
                    val win = live.window ?: return -2
                    if (!win.isActive) return -2
                    win.getBoundsInScreen(windowBounds)
                    if (!bounds.intersect(windowBounds) || bounds.isEmpty) return -2
                    if (!tap(bounds.exactCenterX(), bounds.exactCenterY())) return -2
                }
                repeat(20) {
                    Thread.sleep(200)
                    if (dataSaverControl()?.isChecked == want) return 1
                }
                return -1
            }
            Thread.sleep(200)
        }
        return 0
    }

    /** Moves a slider (volume panel etc.) to fraction 0..1 using accessibility, the way a finger drag would. */
    fun setSlider(namePattern: Regex, fraction: Float): Boolean {
        val sliders = ArrayList<AccessibilityNodeInfo>()
        for (r in roots()) walk(r) { n -> if (n.isVisibleToUser && n.isEnabled && n.rangeInfo != null) sliders.add(n) }
        val pick = sliders.firstOrNull { namePattern.containsMatchIn(label(it) + " " + idWords(it) + " " + (it.parent?.let { p -> label(p) } ?: "")) }
            ?: (if (sliders.size == 1) sliders[0] else null) ?: return false
        val ri = pick.rangeInfo ?: return false
        val value = ri.min + (ri.max - ri.min) * fraction.coerceIn(0f, 1f)
        val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }
        return pick.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
    }

    /** Reads the screen again until two reads in a row match, so we never describe a half-loaded page. */
    fun settledScreen(maxMs: Long = 900L): String {
        val end = System.currentTimeMillis() + maxMs
        var prev = readScreen()
        while (System.currentTimeMillis() < end) {
            Thread.sleep(140)
            val cur = readScreen()
            if (cur == prev) return cur
            prev = cur
        }
        return prev
    }

    fun pageHas(text: String): Boolean = readScreen().contains(text, true)

    /** Taps the right side of a settings row, the way a finger would, then checks whether the switch really moved. */
    fun tapRowSwitch(names: List<String>, want: Boolean): Int {
        for (name in names) {
            val n = find(name).firstOrNull { it.isVisibleToUser } ?: continue
            var row: AccessibilityNodeInfo? = n
            var hops = 0
            while (row != null && hops < 4) {
                val b = Rect(); row.getBoundsInScreen(b)
                if (b.height() >= (24 * resources.displayMetrics.density) && b.width() > b.height()) break
                row = row.parent; hops++
            }
            val r = Rect(); (row ?: n).getBoundsInScreen(r)
            if (r.width() <= 0) continue
            val x = r.right - (48 * resources.displayMetrics.density)
            val y = r.exactCenterY()
            tap(x, y)
            Thread.sleep(700)
            val now = if (want) Regex("(?i)\\b(on|enabled|चालू)\\b") else Regex("(?i)\\b(off|disabled|बंद)\\b")
            return if (now.containsMatchIn(readScreen())) 1 else 0
        }
        return 0
    }

    private fun walk(n: AccessibilityNodeInfo?, depth: Int = 0, f: (AccessibilityNodeInfo) -> Unit) {
        if (n == null || depth > 40) return
        f(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1, f)
    }

    private fun label(n: AccessibilityNodeInfo): String {
        val t = n.text?.toString()?.trim().orEmpty()
        val d = n.contentDescription?.toString()?.trim().orEmpty()
        return when {
            t.isNotEmpty() && d.isNotEmpty() && d != t -> "$t ($d)"
            t.isNotEmpty() -> t
            else -> d
        }
    }

    fun currentPackage(): String = rootInActiveWindow?.packageName?.toString() ?: "unknown"

    private val lastItems = ArrayList<AccessibilityNodeInfo>()

    private fun idWords(n: AccessibilityNodeInfo): String =
        n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.trim().orEmpty()

    /** Text summary of what is on screen, for the AI. Every item gets a number usable with clickIndex(). */
    fun readScreen(): String {
        val sb = StringBuilder("App: ${currentPackage()}\n")
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1)
        val h = dm.heightPixels.coerceAtLeast(1)
        val seen = HashSet<String>()
        lastItems.clear()
        for (r in roots()) walk(r) { n ->
            if (lastItems.size >= 220) return@walk
            val b = Rect(); n.getBoundsInScreen(b)
            if (b.width() <= 0 || b.height() <= 0) return@walk
            if (!n.isVisibleToUser && (b.right <= 0 || b.bottom <= 0 || b.left >= w || b.top >= h)) return@walk
            val actionable = n.isClickable || n.isEditable || n.isCheckable || n.isLongClickable
            var l = label(n).replace("\n", " ")
            if (l.isEmpty() && Build.VERSION.SDK_INT >= 26) l = n.hintText?.toString().orEmpty().replace("\n", " ")
            if (l.isEmpty() && actionable && !n.isEditable) l = rowText(n).replace("\n", " ")
            l = l.take(140)
            if (l.isEmpty() && !actionable) return@walk
            val tags = buildList {
                if (n.isClickable) add("tap")
                if (n.isEditable) add("input")
                if (n.isScrollable) add("scroll")
                if (n.isCheckable) add(if (n.isChecked) "ON" else "OFF")
            }
            val pos = "@" + (b.centerX() * 100 / w) + "%," + (b.centerY() * 100 / h) + "%"
            val name = if (l.isNotEmpty()) l else if (n.isEditable) "(khaali input box)" else {
                val id = idWords(n)
                if (id.isNotEmpty()) "(icon: $id)" else "(bina naam ka button)"
            }
            val line = name + " " + pos + if (tags.isEmpty()) "" else " [${tags.joinToString(",")}]"
            if (seen.add(line)) {
                lastItems.add(n)
                sb.append('[').append(lastItems.size).append("] ").append(line).append('\n')
            }
        }
        return sb.toString()
    }

    /** Tap the numbered item from the last readScreen(). */
    fun clickIndex(i: Int): Boolean {
        val n = lastItems.getOrNull(i - 1) ?: return false
        try { n.refresh() } catch (_: Exception) {}
        return clickNode(n)
    }

    private val SYN = mapOf(
        "सेटिंग्स" to "settings", "सेटिंग" to "settings", "खोजें" to "search", "खोज" to "search", "सर्च" to "search",
        "भेजें" to "send", "भेजो" to "send", "रद्द करें" to "cancel", "रद्द" to "cancel", "ठीक है" to "ok",
        "अनुमति दें" to "allow", "अनुमति" to "allow", "डाउनलोड" to "download", "इंस्टॉल" to "install",
        "खोलें" to "open", "बंद करें" to "close", "सहेजें" to "save", "हटाएं" to "delete", "मिटाएं" to "delete",
        "वापस" to "back", "आगे" to "next", "अगला" to "next", "पिछला" to "previous", "होम" to "home", "कैमरा" to "camera",
        "संपर्क" to "contacts", "संदेश" to "message", "कॉल" to "call", "फ़ोन" to "phone", "फोन" to "phone")

    private fun canon(s: String): String {
        var t = s.lowercase()
        for ((k, v) in SYN) t = t.replace(k, v)
        return t.replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()
    }

    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun fuzzy(a: String, b: String): Boolean {
        if (a.length < 4 || b.length < 4 || kotlin.math.abs(a.length - b.length) > 2) return false
        return lev(a, b) <= (if (maxOf(a.length, b.length) >= 7) 2 else 1)
    }

    private fun score(q: String, qt: List<String>, raw: String, isId: Boolean): Int {
        val c = canon(raw)
        if (c.isEmpty()) return 0
        val pen = if (isId) 15 else 0
        if (c == q) return 100 - pen
        if (c.startsWith("$q ") || c.endsWith(" $q")) return 85 - pen
        if (c.contains(q)) return 72 - pen - (if (c.length > q.length * 4) 10 else 0)
        val ct = c.split(" ")
        if (qt.all { t -> ct.any { it == t || it.startsWith(t) || fuzzy(it, t) } }) return 60 - pen
        return 0
    }

    private fun labelPairs(n: AccessibilityNodeInfo): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>(6)
        n.text?.toString()?.let { if (it.isNotBlank()) out.add(it to false) }
        n.contentDescription?.toString()?.let { if (it.isNotBlank()) out.add(it to false) }
        if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString()?.let { if (it.isNotBlank()) out.add(it to false) }
        if (Build.VERSION.SDK_INT >= 28) {
            n.tooltipText?.toString()?.let { if (it.isNotBlank()) out.add(it to false) }
            n.paneTitle?.toString()?.let { if (it.isNotBlank()) out.add(it to false) }
        }
        if (Build.VERSION.SDK_INT >= 30) n.stateDescription?.toString()?.let { if (it.isNotBlank()) out.add(it to false) }
        val id = idWords(n)
        if (id.isNotEmpty()) out.add(id to true)
        return out
    }

    private fun find(text: String): List<AccessibilityNodeInfo> {
        val q = canon(text)
        if (q.isEmpty()) return emptyList()
        val qt = q.split(" ")
        val scored = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        for (r in roots()) walk(r) { n ->
            var best = 0
            for ((s, isId) in labelPairs(n)) best = maxOf(best, score(q, qt, s, isId))
            if (best > 0) {
                if (n.isClickable || n.isEditable) best += 5
                if (n.isVisibleToUser) best += 3
                scored.add(best to n)
            }
        }
        return scored.sortedByDescending { it.first }.map { it.second }
    }

    class TapOutcome(val delivered: Boolean, val verified: Boolean, val method: String)
    class Match(val node: AccessibilityNodeInfo, val score: Int, val label: String, val runnerUp: Int)

    @Volatile var lastTap = TapOutcome(false, false, "")
    @Volatile private var lastClickedAt = 0L
    @Volatile private var lastWindowAt = 0L

    /** Short note for the AI/user when the last tap did not visibly do anything. */
    fun tapNote(): String = if (lastTap.verified) "" else " The screen did not visibly respond, so the tap may not have registered."

    /** Fingerprint of what is visible (texts, descriptions, switch states): changes when a tap has an effect. */
    private fun screenSig(): Int {
        var h = 17; var count = 0
        for (r in roots()) {
            h = h * 31 + (r.packageName?.toString()?.hashCode() ?: 0)
            walk(r) { n ->
                if (count >= 400 || !n.isVisibleToUser) return@walk
                count++
                h = h * 31 + (n.text?.toString()?.hashCode() ?: 0)
                h = h * 31 + (n.contentDescription?.toString()?.hashCode() ?: 0)
                if (n.isCheckable) h = h * 31 + (if (n.isChecked) 1 else 2)
                if (n.isSelected) h = h * 31 + 3
            }
        }
        return h
    }

    private fun waitForEffect(t0: Long, sig0: Int, maxMs: Long): Boolean {
        val end = t0 + maxMs; var i = 0
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (lastClickedAt >= t0 || lastWindowAt >= t0) return true
            if (i % 2 == 1 && screenSig() != sig0) return true
            i++
            try { Thread.sleep(40) } catch (_: InterruptedException) { return false }
        }
        return lastClickedAt >= t0 || lastWindowAt >= t0 || screenSig() != sig0
    }

    /** One precise tap: the nearest clickable parent gets a real click; a gesture is only the fallback. It is checked, and retried once with the other method only if nothing happened. */
    @Synchronized
    private fun tapNodeVerified(n: AccessibilityNodeInfo): TapOutcome {
        try { n.refresh() } catch (_: Exception) {}
        var target: AccessibilityNodeInfo? = null
        var c: AccessibilityNodeInfo? = n; var hops = 0
        while (c != null && hops < 8) { if (c.isClickable && c.isEnabled) { target = c; break }; c = c.parent; hops++ }
        val b = Rect(); (target ?: n).getBoundsInScreen(b)
        val dm = resources.displayMetrics
        if (!b.intersect(0, 0, dm.widthPixels, dm.heightPixels) || b.width() <= 2 || b.height() <= 2) { val o = TapOutcome(false, false, "off-screen"); lastTap = o; return o }
        val cx = b.exactCenterX(); val cy = b.exactCenterY()
        hand.label("TAP"); hand.approach(cx, cy, true)
        val canWait = android.os.Looper.myLooper() != android.os.Looper.getMainLooper()
        val sig0 = if (canWait) screenSig() else 0
        val t0 = android.os.SystemClock.elapsedRealtime()
        var method = "click"
        var delivered = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!delivered) { method = "gesture"; delivered = gestureRaw(Path().apply { moveTo(cx, cy) }, 70) }
        if (!canWait) { val o = TapOutcome(delivered, false, method); lastTap = o; return o }
        var verified = delivered && waitForEffect(t0, sig0, 550)
        val toggle = n.isCheckable || target?.isCheckable == true
        if (!verified && !toggle) {
            val t1 = android.os.SystemClock.elapsedRealtime()
            if (method == "click") gestureRaw(Path().apply { moveTo(cx, cy) }, 70) else target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            method += "+retry"; delivered = true
            verified = waitForEffect(t1, sig0, 550)
        }
        val o = TapOutcome(delivered, verified, method); lastTap = o
        return o
    }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean = tapNodeVerified(n).delivered

    fun tapNode(n: AccessibilityNodeInfo): TapOutcome { tapNodeVerified(n); return lastTap }

    /** Strict lookup: best on-screen target for a phrase, with the score of the runner-up (to detect ambiguity). */
    fun bestMatch(text: String): Match? {
        val q = canon(text); if (q.isEmpty()) return null
        val qt = q.split(" ")
        val groups = LinkedHashMap<AccessibilityNodeInfo, Pair<Int, String>>()
        for (r in roots()) walk(r) { n ->
            if (!n.isVisibleToUser) return@walk
            var best = 0; var lab = ""
            for ((s, isId) in labelPairs(n)) { val sc = score(q, qt, s, isId); if (sc > best) { best = sc; lab = s } }
            if (best > 0) {
                var t: AccessibilityNodeInfo = n; var p: AccessibilityNodeInfo? = n; var hops = 0
                while (p != null && hops < 6) { if (p.isClickable) { t = p; break }; p = p.parent; hops++ }
                if (t.isClickable || t.isEditable) best += 5
                val old = groups[t]
                if (old == null || best > old.first) groups[t] = best to lab
            }
        }
        val ranked = groups.entries.sortedByDescending { it.value.first }
        val top = ranked.firstOrNull() ?: return null
        return Match(top.key, top.value.first, top.value.second, ranked.getOrNull(1)?.value?.first ?: 0)
    }

    class ScreenItem(val node: AccessibilityNodeInfo, val label: String, val clickable: Boolean, val cx: Int, val cy: Int)

    /** Everything visible, with labels and positions, for matching without any AI. */
    fun screenItems(): List<ScreenItem> {
        readScreen()
        return lastItems.map { n ->
            val b = Rect(); n.getBoundsInScreen(b)
            var l = label(n).replace("\n", " ")
            if (l.isEmpty() && n.isClickable) l = rowText(n).replace("\n", " ")
            ScreenItem(n, l.take(160), n.isClickable || n.isEditable, b.centerX(), b.centerY())
        }
    }

    fun itemLabel(i: Int): String = lastItems.getOrNull(i - 1)?.let { label(it) } ?: ""
    fun visibleLabels(k: Int): String = lastItems.map { label(it) }.filter { it.isNotBlank() }.distinct().take(k).joinToString(", ")

    fun clickText(text: String): Boolean {
        val m = bestMatch(text) ?: return false
        if (m.score < 72) return false
        return clickNode(m.node)
    }

    /** Looks, waits once, then scrolls down (up to 6 times) to find the item, scrolling back afterwards if not found. */
    fun clickTextSmart(text: String): Boolean {
        if (clickText(text)) return true
        Thread.sleep(250)
        if (clickText(text)) return true
        var downs = 0
        while (downs < 6) {
            if (!scroll("down")) break
            downs++
            Thread.sleep(300)
            if (clickText(text)) return true
        }
        repeat(downs) { scroll("up"); Thread.sleep(300) }
        return false
    }

    private fun subtreeSize(n: AccessibilityNodeInfo, limit: Int): Int {
        var c = 0
        walk(n) { c++ }
        return if (c > limit) limit + 1 else c
    }

    private fun stateOf(n: AccessibilityNodeInfo): Boolean? {
        if (n.isCheckable) return n.isChecked
        val sd = if (Build.VERSION.SDK_INT >= 30) n.stateDescription?.toString()?.lowercase().orEmpty() else ""
        val txt = sd + " " + n.contentDescription?.toString()?.lowercase().orEmpty()
        return when {
            Regex("\\b(off|disabled)\\b|बंद").containsMatchIn(txt) -> false
            Regex("\\b(on|enabled)\\b|चालू").containsMatchIn(txt) -> true
            else -> null
        }
    }

    private fun applyState(n: AccessibilityNodeInfo, cur: Boolean, want: Boolean): Int {
        if (cur == want) return 2
        if (!clickNode(n)) return 0
        repeat(30) {
            Thread.sleep(70)
            val fresh = try { n.refresh() } catch (_: Exception) { false }
            if (fresh && stateOf(n) == want) return 1
        }
        return -1
    }

    private fun switchInRow(label: AccessibilityNodeInfo, want: Boolean): Int {
        var c: AccessibilityNodeInfo? = label
        var hops = 0
        while (c != null && hops < 5) {
            if (subtreeSize(c, 15) > 15) break
            val own = stateOf(c)
            if (own != null && (c.isCheckable || c.isClickable)) return applyState(c, own, want)
            var sw: AccessibilityNodeInfo? = null
            walk(c) { n -> if (sw == null && n.isCheckable) sw = n }
            val s = sw
            if (s != null) return applyState(s, s.isChecked, want)
            c = c.parent
            hops++
        }
        return 0
    }

    private val badLabelTokens = listOf("vowifi", "vo wifi", "wifi calling", "calling", "hotspot", "direct", "sharing", "tether", "volte", "assistant", "saver")
    private fun normLabel(s: String) = s.lowercase().replace('\u2011', '-').replace('\u2010', '-').replace("wi-fi", "wifi").replace("wi fi", "wifi").replace("-", " ").trim()

    /** True only for a real match of the label: "Wi-Fi" must not match "VoWiFi", "Wi-Fi calling", "Wi-Fi hotspot" and the like. */
    private fun labelMatches(n: AccessibilityNodeInfo, name: String): Boolean {
        val want = normLabel(name)
        val labels = exactLabels(n).map { normLabel(it) }
        if (labels.isEmpty()) return true
        return labels.any { l -> Regex("(^|[^a-z])" + Regex.escape(want) + "($|[^a-z])").containsMatchIn(l) && badLabelTokens.none { b -> l.contains(b) && !want.contains(b) } }
    }

    /** Finds a label (any of names) and flips the switch/tile that belongs to it. 1 = changed, 2 = already so, 0 = not found. */
    fun flipSwitch(names: List<String>, want: Boolean): Int {
        for (name in names) {
            for (n in find(name).take(6)) {
                if (!n.isVisibleToUser) continue
                if (!labelMatches(n, name)) continue
                val r = switchInRow(n, want)
                if (r != 0) return r
            }
        }
        return 0
    }

    fun flipFirstSwitch(want: Boolean): Int {
        var target: AccessibilityNodeInfo? = null
        for (r in roots()) { walk(r) { n -> if (target == null && n.isVisibleToUser && n.isCheckable) target = n }; if (target != null) break }
        val t = target ?: return 0
        return applyState(t, t.isChecked, want)
    }

    private fun rowText(n: AccessibilityNodeInfo, depth: Int = 0, sb: StringBuilder = StringBuilder()): String {
        if (depth > 5 || sb.length > 400) return sb.toString()
        val t = label(n)
        if (t.isNotEmpty()) { if (sb.isNotEmpty()) sb.append(" | "); sb.append(t) }
        for (i in 0 until n.childCount) n.getChild(i)?.let { rowText(it, depth + 1, sb) }
        return sb.toString()
    }

    /** Scores every visible clickable row and taps the best one, never just the first. Returns the tapped row's text, or null if nothing scored at least minScore. */
    fun clickBest(minScore: Int, scorer: (String, Rect) -> Int): String? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = -1
        var bestText = ""
        val r = Rect()
        for (root in roots()) walk(root) { n ->
            if (!n.isVisibleToUser || !n.isClickable) return@walk
            val t = rowText(n)
            if (t.isBlank()) return@walk
            n.getBoundsInScreen(r)
            val s = scorer(t, r)
            if (s > bestScore) { bestScore = s; best = n; bestText = t }
        }
        val b = best ?: return null
        if (bestScore < minScore) return null
        return if (clickNode(b)) bestText else null
    }

    fun clickFirstMatching(pred: (AccessibilityNodeInfo) -> Boolean): Boolean {
        var target: AccessibilityNodeInfo? = null
        for (r in roots()) { walk(r) { n -> if (target == null && n.isVisibleToUser && pred(n)) target = n }; if (target != null) break }
        return target?.let { clickNode(it) } ?: false
    }

    private fun showHandForPath(path: Path, duration: Long) {
        try {
            val pm = android.graphics.PathMeasure(path, false)
            val a = FloatArray(2); val b = FloatArray(2)
            pm.getPosTan(0f, a, null); pm.getPosTan(pm.length, b, null)
            val dx = b[0] - a[0]; val dy = b[1] - a[1]
            hand.label(if (pm.length <= 8f) (if (duration >= 500) "LONG PRESS" else "TAP")
                else if (Math.abs(dy) >= Math.abs(dx)) (if (dy < 0) "SWIPE UP" else "SWIPE DOWN") else (if (dx < 0) "SWIPE LEFT" else "SWIPE RIGHT"))
            hand.approach(a[0], a[1])
            if (pm.length > 8f) hand.drag(b[0], b[1], duration)
        } catch (_: Exception) { }
    }

    fun gesture(path: Path, duration: Long): Boolean {
        showHandForPath(path, duration)
        return gestureRaw(path, duration)
    }

    private fun gestureRaw(path: Path, duration: Long): Boolean {
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        val latch = CountDownLatch(1)
        var ok = false
        val started = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        if (!started) return false
        latch.await(3, TimeUnit.SECONDS)
        return ok
    }

    data class OcrItem(val text: String, val box: Rect)

    fun screenshotBitmap(): android.graphics.Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        val latch = CountDownLatch(1)
        var out: android.graphics.Bitmap? = null
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    try {
                        val hb = r.hardwareBuffer
                        val b = android.graphics.Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        out = b?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        hb.close()
                    } catch (_: Exception) {}
                    latch.countDown()
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
        } catch (_: Exception) { return null }
        latch.await(5, TimeUnit.SECONDS)
        return out
    }

    /** Reads the visible text straight from a screenshot (works when an app hides its labels from Accessibility). */
    fun ocr(): List<OcrItem> {
        val bmp = screenshotBitmap() ?: return emptyList()
        return try {
            val rec = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
            val res = com.google.android.gms.tasks.Tasks.await(rec.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bmp, 0)), 10, TimeUnit.SECONDS)
            val items = ArrayList<OcrItem>()
            for (blk in res.textBlocks) for (line in blk.lines) {
                line.boundingBox?.let { items.add(OcrItem(line.text, it)) }
                for (el in line.elements) { val bb = el.boundingBox; if (bb != null && el.text != line.text) items.add(OcrItem(el.text, bb)) }
            }
            items
        } catch (e: Exception) { emptyList() } finally { bmp.recycle() }
    }

    fun itemCount(): Int = lastItems.size

    fun ocrSection(): String {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(1); val h = dm.heightPixels.coerceAtLeast(1)
        val items = ocr().distinctBy { it.text + it.box.centerX() / 40 + "," + it.box.centerY() / 40 }.take(90)
        if (items.isEmpty()) return ""
        val sb = StringBuilder("\n[Accessibility se kam cheezein mili. Niche screen par dikhne wala text (OCR) hai. Dabaane ke liye tap_visible_text use karo]\n")
        for (it in items) sb.append("ocr: ").append(it.text).append(" @").append(it.box.centerX() * 100 / w).append("%,").append(it.box.centerY() * 100 / h).append("%\n")
        return sb.toString()
    }

    private fun nrm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun tapVisibleText(text: String, exact: Boolean = false): Boolean {
        val q = nrm(text)
        if (q.isEmpty()) return false
        val items = ocr()
        val hit = items.filter { nrm(it.text) == q }.minByOrNull { it.box.width() * it.box.height() }
            ?: (if (exact) null else items.filter { nrm(it.text).contains(q) }.minByOrNull { it.box.width() * it.box.height() })
        if (hit == null) return false
        return tap(hit.box.exactCenterX(), hit.box.exactCenterY())
    }

    private fun exactLabels(n: AccessibilityNodeInfo): List<String> =
        listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).map { it.trim().lowercase() }

    fun appLabels(pkg: String): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() != pkg) return emptyList()
        val out = mutableListOf<String>()
        walk(root) { n -> if (n.isVisibleToUser) out.addAll(exactLabels(n)) }
        return out
    }

    fun clickAppLabel(pkg: String, labels: Set<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        var target: AccessibilityNodeInfo? = null
        walk(root) { n -> if (target == null && n.isVisibleToUser && n.isEnabled && n.isClickable && exactLabels(n).any { it in labels }) target = n }
        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    /** The app really in front, even for games that expose no views. Ignores Jarvis' own overlay and the system UI. */
    fun foregroundPkg(): String {
        val own = packageName
        val a = try { rootInActiveWindow?.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
        if (a.isNotBlank() && a != own && !a.contains("systemui")) return a
        return try {
            (windows ?: emptyList()).filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { it.layer }
                .mapNotNull { w -> w.root?.packageName?.toString() }
                .firstOrNull { it != own && !it.contains("systemui") } ?: a
        } catch (_: Exception) { a }
    }

    // ---------- fast touches used by the game / screen agent (the hand follows but never delays the touch) ----------
    fun hintLabel(t: String) { hand.label(t) }

    /** Taps one point several times (double tap = 2, triple = 3 ...): the strokes are sent in one gesture with a short fixed gap, so Android reads them as real multi-taps. Returns how many taps were delivered. */
    fun multiTapAt(x: Float, y: Float, times: Int): Int {
        val total = times.coerceIn(1, 100)
        hand.label("TAP x$total"); hand.approach(x, y, false)
        var left = total; var done = 0
        while (left > 0) {
            val batch = minOf(left, 9)
            val gb = GestureDescription.Builder()
            for (i in 0 until batch) gb.addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, i * 110L, 40L))
            val latch = CountDownLatch(1); var ok = false
            val started = dispatchGesture(gb.build(), object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(d: GestureDescription?) { latch.countDown() }
            }, null)
            if (!started) break
            latch.await(6, TimeUnit.SECONDS)
            if (!ok) break
            done += batch; left -= batch
            if (left > 0) try { Thread.sleep(110) } catch (_: Exception) { }
        }
        return done
    }

    /** What AppKnowledge remembers: the labels of controls (buttons, switches, fields, tabs) of the window in front, visible or hidden. Text content (messages, names, numbers, passwords) is never stored. */
    fun controlsSnapshot(): Pair<String, List<Triple<String, Boolean, Boolean>>> {
        val out = ArrayList<Triple<String, Boolean, Boolean>>()
        var pkg = "unknown"
        for (r in roots()) {
            pkg = r.packageName?.toString() ?: pkg
            walk(r) { n ->
                if (n.isPassword) return@walk
                if (!(n.isClickable || n.isCheckable || n.isEditable || n.isLongClickable)) return@walk
                val l = label(n).trim()
                if (l.length !in 2..32 || l.count { it.isDigit() } > 3 || l.contains('@')) return@walk
                out.add(Triple(l, n.isVisibleToUser, n.isCheckable))
            }
        }
        return pkg to out
    }

    fun gameTap(x: Float, y: Float): Boolean { hand.label("GAME TAP"); hand.approach(x, y, false); return gestureRaw(Path().apply { moveTo(x, y) }, 40) }

    fun gameSwipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        hand.label("GAME SWIPE"); hand.approach(x1, y1, false); hand.drag(x2, y2, ms)
        return gestureRaw(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, ms)
    }

    fun gameHold(x: Float, y: Float, ms: Long): Boolean { hand.label("GAME HOLD"); hand.approach(x, y, false); return gestureRaw(Path().apply { moveTo(x, y) }, ms) }

    /** Taps the n-th big list entry on screen (video cards, results, posts). A size-based guess, so it can be wrong on unusual layouts. */
    fun tapNth(n: Int): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels; val h = dm.heightPixels
        val items = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        for (r in roots()) walk(r) { nd ->
            if (!nd.isVisibleToUser || !nd.isClickable) return@walk
            val b = Rect(); nd.getBoundsInScreen(b)
            val lab = exactLabels(nd).joinToString(" ")
            if (b.width() >= w * 0.6 && b.height() >= h * 0.08 && b.top > h * 0.08 && b.bottom < h * 0.98 && (lab.length > 12 || nd.childCount > 2)) items.add(b.top to nd)
        }
        val sorted = items.sortedBy { it.first }
        val uniq = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
        for (p in sorted) if (uniq.isEmpty() || p.first - uniq.last().first > h * 0.05) uniq.add(p)
        val pick = uniq.getOrNull(n - 1) ?: return false
        return clickNode(pick.second)
    }

    /** Taps a visible option whose text starts with the number, like "720p" or "1.5x". */
    fun clickLabelStarting(prefix: String): Boolean {
        var t: AccessibilityNodeInfo? = null
        val re = Regex("^" + Regex.escape(prefix) + "(?![0-9.])")
        for (r in roots()) { walk(r) { n -> if (t == null && n.isVisibleToUser && exactLabels(n).any { re.containsMatchIn(it) }) t = n }; if (t != null) break }
        return t?.let { clickNode(it) } ?: false
    }

    /** Taps the visible text; if it is not on screen, opens the app's settings/more menu first and tries again. */
    fun clickTextOrOpenMenu(text: String): Boolean {
        if (clickText(text)) return true
        for (m in listOf("settings", "more options", "more", "options", "menu", "सेटिंग", "और विकल्प")) {
            if (clickFirstMatching { n -> n.isClickable && exactLabels(n).any { it == m } }) { Thread.sleep(600); if (clickText(text)) return true }
        }
        return false
    }

    fun clickAppTextAll(pkg: String, tokens: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        var editBottom = 0
        walk(root) { n -> if (n.isVisibleToUser && n.isEditable) { val r = Rect(); n.getBoundsInScreen(r); if (r.bottom > editBottom) editBottom = r.bottom } }
        var best: AccessibilityNodeInfo? = null
        var bestTop = Int.MAX_VALUE
        walk(root) { n ->
            if (n.isVisibleToUser && !n.isEditable) {
                val l = exactLabels(n).joinToString(" ")
                if (l.isNotEmpty() && tokens.all { it in l }) {
                    val r = Rect(); n.getBoundsInScreen(r)
                    if (r.top >= editBottom && r.top < bestTop) { best = n; bestTop = r.top }
                }
            }
        }
        return best?.let { clickNode(it) } ?: false
    }

    fun appSearchField(pkg: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        var found = false
        walk(root) { n ->
            if (n.isVisibleToUser && n.isEditable && !n.isPassword &&
                (exactLabels(n) + listOf(n.hintText?.toString().orEmpty().lowercase())).any { it in setOf("search", "search instagram", "खोजें", "सर्च") }) found = true
        }
        return found
    }

    fun editableVisible(pkg: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        var found = false
        walk(root) { n -> if (n.isVisibleToUser && n.isEditable && !n.isPassword) found = true }
        return found
    }

    fun clickAppContains(pkg: String, needles: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        var target: AccessibilityNodeInfo? = null
        walk(root) { n ->
            if (target == null && n.isVisibleToUser && n.isEnabled &&
                (exactLabels(n) + listOf(n.hintText?.toString().orEmpty().lowercase())).any { l -> needles.any { l.contains(it) } }) target = n
        }
        return target?.let { clickNode(it) } ?: false
    }

    fun countExact(texts: List<String>): Int {
        val want = texts.map { it.lowercase() }.toSet()
        val found = HashSet<String>()
        for (r in roots()) walk(r) { n -> if (n.isVisibleToUser) exactLabels(n).forEach { if (it in want) found.add(it) } }
        return found.size
    }

    fun clickExact(texts: List<String>): Boolean {
        val want = texts.map { it.lowercase() }.toSet()
        return clickFirstMatching { n -> exactLabels(n).any { it in want } }
    }

    /** Phone numbers visible on the current screen, digits only. */
    fun screenNumbers(): List<String> {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return emptyList()
        val out = LinkedHashSet<String>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            val t = n.text?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty()
            Regex("(?<!\\d)(?:\\+?91[\\s-]?)?([6-9]\\d{9})(?!\\d)").findAll(t.replace(" ", "")).forEach { out.add(it.groupValues[1]) }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return out.toList()
    }

    fun screenTextAll(): String {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return ""
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            n.text?.toString()?.takeIf { it.isNotBlank() }?.let { sb.append(it).append('\n') }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return sb.toString().trim()
    }

    fun pasteClipboard(): Boolean {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return false
        val text = try {
            val cm = JarvisApp.app.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(JarvisApp.app)?.toString().orEmpty()
        } catch (_: Exception) { "" }
        if (text.isBlank()) return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun screenHasNumber(num: String): Boolean {
        val want = num.filter { it.isDigit() }
        if (want.length < 2) return false
        var hit = false
        for (r in roots()) walk(r) { n ->
            if (n.isVisibleToUser) exactLabels(n).forEach { l -> if (l.filter { c -> c.isDigit() } == want && l.length <= want.length + 6) hit = true }
        }
        if (hit) return true
        return ocr().any { o -> o.text.filter { c -> c.isDigit() } == want }
    }

    fun tap(x: Float, y: Float): Boolean = gesture(Path().apply { moveTo(x, y) }, 60)

    /** dir = direction the FINGER moves: up = finger goes up, left = finger goes left. */
    fun swipe(dir: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
        val p = Path()
        when (dir) {
            "up" -> { p.moveTo(w / 2, h * 0.75f); p.lineTo(w / 2, h * 0.30f) }
            "down" -> { p.moveTo(w / 2, h * 0.30f); p.lineTo(w / 2, h * 0.75f) }
            "left" -> { p.moveTo(w * 0.85f, h / 2); p.lineTo(w * 0.15f, h / 2) }
            "right" -> { p.moveTo(w * 0.15f, h / 2); p.lineTo(w * 0.85f, h / 2) }
            else -> return false
        }
        return gesture(p, 200)
    }

    /** dir = where you want to read: down shows content below, up shows content above. */
    private fun scrollHint(b: Rect, dir: String) {
        val s = 140f * resources.displayMetrics.density
        val cx = b.exactCenterX(); val cy = b.exactCenterY()
        val end = when (dir) { "down" -> cx to cy - s; "up" -> cx to cy + s; "right" -> cx - s to cy; else -> cx + s to cy }
        hand.label("SCROLL " + dir.uppercase()); hand.approach(cx, cy, false); hand.drag(end.first, end.second, 260)
    }

    fun scroll(dir: String): Boolean {
        if (dir !in listOf("up", "down", "left", "right")) return false
        var target: AccessibilityNodeInfo? = null
        var bestArea = 0
        for (r in roots()) walk(r) { n ->
            if (n.isScrollable && n.isVisibleToUser) {
                val b = Rect(); n.getBoundsInScreen(b)
                val area = b.width() * b.height()
                if (area > bestArea) { bestArea = area; target = n }
            }
        }
        val act = when (dir) {
            "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
            else -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
        }
        target?.let { t -> val bb = Rect(); t.getBoundsInScreen(bb); scrollHint(bb, dir) }
        if (target?.performAction(act) == true) return true
        val finger = when (dir) { "down" -> "up"; "up" -> "down"; "right" -> "left"; else -> "right" }
        return swipe(finger)
    }

    fun longPress(text: String): Boolean {
        val n = find(text).firstOrNull() ?: return false
        var c: AccessibilityNodeInfo? = n
        while (c != null) {
            if (c.isLongClickable && c.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
            c = c.parent
        }
        val b = Rect(); n.getBoundsInScreen(b)
        return gesture(Path().apply { moveTo(b.exactCenterX(), b.exactCenterY()) }, 700)
    }

    fun editAction(action: String): Boolean {
        var field: AccessibilityNodeInfo? = null
        for (r in roots()) { field = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT); if (field != null) break }
        val n = field ?: return false
        return when (action) {
            "copy" -> n.performAction(AccessibilityNodeInfo.ACTION_COPY)
            "paste" -> n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            "cut" -> n.performAction(AccessibilityNodeInfo.ACTION_CUT)
            "select_all" -> {
                val args = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, n.text?.length ?: 0)
                }
                n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
            }
            else -> false
        }
    }

    fun allVisibleText(): String {
        val seen = LinkedHashSet<String>()
        for (r in roots()) walk(r) { n ->
            if (n.isVisibleToUser && !n.isPassword) {
                val s = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
                if (s.isNotEmpty()) seen.add(s)
            }
        }
        return seen.joinToString("\n").take(20000)
    }

    fun textContaining(phrase: String): String? {
        val p = phrase.trim().lowercase()
        if (p.length < 2) return null
        var best: String? = null
        for (r in roots()) walk(r) { n ->
            if (n.isVisibleToUser && !n.isPassword) {
                val s = n.text?.toString().orEmpty()
                val cur = best
                if (s.lowercase().contains(p) && (cur == null || s.length < cur.length)) best = s
            }
        }
        return best
    }

    fun typeText(text: String, append: Boolean = false): Boolean {
        hand.label("TYPING")
        var field: AccessibilityNodeInfo? = null
        for (r in roots()) { field = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT); if (field?.isEditable == true) break else field = null }
        if (field == null) for (r in roots()) { walk(r) { n -> if (field == null && n.isEditable && n.isVisibleToUser) field = n }; if (field != null) break }
        val f = field ?: return false
        f.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        f.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val value = if (append) (f.text?.toString().orEmpty() + text) else text
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun pressEnter(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) {
            for (r in roots()) {
                val f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: continue
                if (f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
            }
        }
        return clickText("search") || clickText("send") || clickText("go")
    }

    fun key(k: String): Boolean {
        val lb = mapOf("back" to "BACK", "home" to "HOME", "recents" to "RECENT APPS", "notifications" to "NOTIFICATIONS", "quick_settings" to "QUICK SETTINGS",
            "power_menu" to "POWER MENU", "lock" to "LOCK SCREEN", "screenshot" to "SCREENSHOT", "enter" to "ENTER")[k]
        if (lb != null) hand.label(lb)
        return keyRaw(k)
    }

    private fun keyRaw(k: String): Boolean = when (k) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "power_menu" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        "lock" -> Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        "screenshot" -> Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        "split_screen" -> performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        "enter" -> pressEnter()
        else -> false
    }
}
