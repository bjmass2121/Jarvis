package com.bhupendra.jarvis

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock

/**
 * Hands-free auto scrolling. Two separate modes:
 *  - Auto scroll / swipe mode: scrolls or swipes in one direction again and again (every 1 second, or every N seconds / minutes).
 *  - Auto reel / video / shorts mode: follows advancing video progress, checks for a restarted frame, and uses a timer when detection is unavailable. Ad reels are swiped away at once.
 * Both stay on until the user says stop or the app they were started in is closed or left.
 * A direction said while a mode runs ("scroll down") is done immediately, once, and the mode keeps running.
 * "scroll down 2 sec" = one time after 2 seconds. "scroll down every 2 sec" = again and again.
 */
object AutoMode {
    enum class Kind { NONE, SCROLL, REEL }
    class TimeSpec(val ms: Long, val repeat: Boolean)

    private const val REEL_SWIPE_RETRY_MS = 1_000L
    private const val REEL_MAX_SWIPE_FAILURES = 5

    @Volatile var kind = Kind.NONE
        private set
    @Volatile private var pending = Kind.NONE
    @Volatile private var pendingTs: TimeSpec? = null
    @Volatile private var pendingAt = 0L
    @Volatile private var dir = "down"
    @Volatile private var verb = "scroll"
    @Volatile private var intervalMs = 1000L
    @Volatile private var reelFallbackMs: Long? = null
    @Volatile private var gen = 0
    @Volatile private var onceGen = 0
    @Volatile private var startedAt = 0L
    @Volatile private var targetPkg = ""
    @Volatile private var leaveSince = 0L
    @Volatile private var manualReset = false

    private val DIRS = mapOf("up" to "up", "upar" to "up", "uppar" to "up", "upper" to "up", "down" to "down", "neeche" to "down", "niche" to "down", "nichhe" to "down",
        "left" to "left", "baayen" to "left", "bayen" to "left", "baye" to "left", "baen" to "left", "right" to "right", "daayen" to "right", "dayen" to "right", "daye" to "right", "daen" to "right")
    private val NUMW = mapOf("half" to 0.5, "aadha" to 0.5, "adha" to 0.5, "aadhe" to 0.5, "ek" to 1.0, "one" to 1.0, "do" to 2.0, "two" to 2.0, "teen" to 3.0, "three" to 3.0,
        "char" to 4.0, "four" to 4.0, "paanch" to 5.0, "five" to 5.0, "das" to 10.0, "ten" to 10.0)

    private fun w(vararg words: String) = "(?<![\\p{L}\\p{M}])(?:" + words.joinToString("|") + ")(?![\\p{L}\\p{M}])"
    private val AUTO = Regex(w("auto", "ऑटो", "आटो", "ओटो"))
    private val MODE = Regex(w("mode", "मोड"))
    private val REELW = Regex(w("reel", "reels", "real", "really", "rill", "short", "shorts", "video", "videos", "रील", "रील्स", "शॉर्ट", "शॉर्ट्स", "वीडियो"))
    private val SCROLLW = Regex(w("scroll", "scrolling", "swipe", "swiping", "slide"))
    private val ON = Regex(w("on", "chalu", "start", "shuru", "active", "enable", "ऑन", "चालू", "शुरू", "laga", "lagao"))
    private val OFF = Regex(w("off", "band", "bandh", "stop", "ruko", "ruk", "rok", "roko", "disable", "khatam", "bas", "ऑफ", "बंद", "रुको", "बस"))
    private val CANCEL = Regex(w("cancel", "nahi", "nahin", "rehne", "rahne", "chhodo", "chodo", "forget"))
    private val OTHER = Regex(w("wifi", "bluetooth", "hotspot", "data", "torch", "volume", "music", "song", "gaana", "alarm", "brightness", "flashlight"))
    private val EVERYW = Regex(w("every", "har", "each", "per", "pratyek"))
    private val AFTERW = Regex(w("baad", "bad", "after", "in", "later", "mein", "me"))
    private val TIME = Regex("(?<![\\d.])(\\d+(?:\\.\\d+)?|half|aadha|adha|aadhe|ek|one|do|two|teen|three|char|four|paanch|five|das|ten)\\s*(milliseconds?|millisec|ms|seconds?|secs?|sekand|s|minutes?|mins?|mints?|minit|ghanta|ghante|hours?|hrs?|days?|din)(?![a-z])")

    fun running() = kind != Kind.NONE

    private fun fmt(ms: Long): String = when {
        ms < 1000L -> "$ms millisecond"
        ms < 60_000L -> (ms / 1000.0).toString().removeSuffix(".0") + " second"
        ms < 3_600_000L -> (ms / 60_000.0).toString().removeSuffix(".0") + " minute"
        ms < 86_400_000L -> (ms / 3_600_000.0).toString().removeSuffix(".0") + " hour"
        else -> (ms / 86_400_000.0).toString().removeSuffix(".0") + " day"
    }

    fun describe(): String = when (kind) {
        Kind.SCROLL -> "ON: auto " + verb + " " + dir + ", har " + fmt(intervalMs)
        Kind.REEL -> "ON: auto reel/video, har video khatam hone par " + fingerDirText()
        else -> "OFF"
    }

    private fun opposite(d: String) = when (d) { "up" -> "down"; "down" -> "up"; "left" -> "right"; else -> "left" }
    private fun fingerDir() = if (verb == "swipe") dir else opposite(dir)
    private fun fingerDirText() = "swipe " + fingerDir()

    private fun ascii(s: String): String = s.map { if (it in '\u0966'..'\u096F') ('0' + (it - '\u0966')) else it }.joinToString("")

    /** "every 19 sec" -> repeat every 19 s; "2 sec" / "1 min baad" -> once after that time. Decimals and "half sec" work. */
    fun parseTime(raw: String): TimeSpec? {
        val low = ascii(raw.lowercase())
        val m = TIME.find(low) ?: return null
        val n = m.groupValues[1].toDoubleOrNull() ?: NUMW[m.groupValues[1]] ?: return null
        val u = m.groupValues[2]
        val mult = when { u == "ms" || u.startsWith("milli") -> 1.0; u.startsWith("min") -> 60_000.0; u.startsWith("h") || u.startsWith("ghant") -> 3_600_000.0; u.startsWith("d") -> 86_400_000.0; else -> 1000.0 }
        val ms = (n * mult).toLong().coerceIn(100L, 7 * 86_400_000L)
        return TimeSpec(ms, EVERYW.containsMatchIn(low))
    }

    fun isStop(raw: String): Boolean {
        if (!running()) return false
        val low = raw.lowercase().replace(Regex("[\\p{Punct}।]+"), " ").replace(Regex("\\s+"), " ").trim()
        val words = low.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 6) return false
        if (OTHER.containsMatchIn(low)) return false
        if (!OFF.containsMatchIn(low)) return false
        return words.size <= 3 || MODE.containsMatchIn(low) || AUTO.containsMatchIn(low) || SCROLLW.containsMatchIn(low) || REELW.containsMatchIn(low)
    }

    private fun parseDir(words: List<String>): String? = words.firstNotNullOfOrNull { DIRS[it] }
    private fun parseVerb(words: List<String>, k: Kind): String =
        if (words.any { it == "swipe" || it == "swiping" || it == "slide" }) "swipe" else if (words.any { it == "scroll" || it == "scrolling" }) "scroll" else if (k == Kind.REEL) "swipe" else "scroll"

    fun tryHandle(t: String, raw: String = t): String? {
        val low = ascii(t.lowercase()).trim()
            .replace(Regex("[\\p{Punct}।]+"), " ")
            .replace(Regex("\\s+"), " ")
        val words = low.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val mode = MODE.containsMatchIn(low)
        val auto = AUTO.containsMatchIn(low)
        val scrW = SCROLLW.containsMatchIn(low)
        val reelW = REELW.containsMatchIn(low)
        val reel = reelW && (scrW || (auto && mode))
        val scr = scrW && (auto || mode) && !reel
        val on = ON.containsMatchIn(low)
        val off = OFF.containsMatchIn(low)
        val ts = parseTime(raw)
        val d0 = parseDir(words)

        if ((running() || pending != Kind.NONE) && off && (auto || mode || scrW || reelW || words.size <= 3)) {
            stop()
            return "Auto mode off."
        }
        if (pending != Kind.NONE && SystemClock.elapsedRealtime() - pendingAt < 120_000L) {
            if (CANCEL.containsMatchIn(low)) {
                pending = Kind.NONE; pendingTs = null
                return "Theek hai, auto mode shuru nahi kiya."
            }
            if (d0 != null && words.size <= 12) {
                val k = pending
                val pts = ts ?: pendingTs
                pending = Kind.NONE; pendingTs = null
                return begin(k, d0, if (k == Kind.REEL) "swipe" else parseVerb(words, k), pts)
            }
        } else if (pending != Kind.NONE) {
            pending = Kind.NONE; pendingTs = null
        }

        if ((scr || reel) && on && !off && d0 == null) {
            pending = if (reel) Kind.REEL else Kind.SCROLL
            pendingTs = ts
            pendingAt = SystemClock.elapsedRealtime()
            return if (reel) "Reel, Shorts ya Video mode kis direction mein chalaun? Up, down, left ya right boliye."
                else "Auto scroll/swipe kis direction mein karun? Up, down, left ya right boliye."
        }
        if ((scr || reel) && off && !on) {
            val was = running() || pending != Kind.NONE
            stop()
            return if (was) "Mode off." else "Mode pehle se off hai."
        }
        if (reel && !off && (on || d0 != null || Regex("\\b(karo|kar do|chalao|start|shuru)\\b").containsMatchIn(low))) {
            return begin(Kind.REEL, d0 ?: "down", "swipe", ts)
        }
        if (scr && !off && on) {
            if (d0 == null) {
                pending = Kind.SCROLL; pendingTs = ts; pendingAt = SystemClock.elapsedRealtime()
                return "Auto scroll/swipe kis direction mein karun? Up, down, left ya right boliye."
            }
            return begin(Kind.SCROLL, d0, parseVerb(words, Kind.SCROLL), ts)
        }
        if (running()) {
            if (ts != null && ts.repeat && d0 == null) {
                if (kind == Kind.SCROLL) {
                    intervalMs = ts.ms
                    return "Theek hai, ab har " + fmt(ts.ms) + " mein " + verb + " " + dir + "."
                }
                reelFallbackMs = ts.ms
                return "Theek hai. Video khatam hone ka pata na chale to ${fmt(ts.ms)} baad agla karunga."
            }
            if (d0 != null && words.size <= 12) {
                val v = parseVerb(words, kind)
                if (ts != null && ts.repeat && kind == Kind.SCROLL) {
                    dir = d0; verb = v; intervalMs = ts.ms
                    return "Theek hai, ab har " + fmt(ts.ms) + " mein " + v + " " + d0 + "."
                }
                if (ts != null && !ts.repeat) {
                    once(ts.ms, d0, v)
                    return "Theek hai, " + fmt(ts.ms) + " baad ek baar " + v + " " + d0 + " karunga."
                }
                return if (manual(d0, v)) "Ho gaya." else "Ye nahi ho paya."
            }
        }
        if (!running() && pending == Kind.NONE && scrW && d0 != null && ts != null && words.size <= 12) {
            if (ts.repeat || AFTERW.containsMatchIn(low))
                return begin(Kind.SCROLL, d0, parseVerb(words, Kind.SCROLL), ts)
        }
        return null
    }

    private fun begin(k: Kind, d: String, v: String, ts: TimeSpec?): String {
        if (ts != null && !ts.repeat) {
            JarvisAccessibility.instance ?: return "Auto mode ke liye Setup mein Jarvis Control (Accessibility) on kijiye."
            once(ts.ms, d, v)
            return fmt(ts.ms) + " baad ek baar " + v + " " + d + "."
        }
        if (k == Kind.SCROLL) {
            intervalMs = ts?.ms ?: 1000L
            reelFallbackMs = null
        } else {
            // A fallback is session-specific; never inherit an old user's timer.
            reelFallbackMs = ts?.ms
        }
        return start(k, d, v)
    }

    private fun start(k: Kind, d: String, v: String): String {
        val acc0 = JarvisAccessibility.instance ?: return "Auto mode ke liye Setup mein Jarvis Control (Accessibility) on kijiye."
        val cur = acc0.foregroundPkg()
        targetPkg = if (isNeutral(cur)) "" else cur; leaveSince = 0L; manualReset = false
        gen++
        dir = d; verb = v; kind = k; startedAt = SystemClock.elapsedRealtime()
        val my = gen
        Thread { try { if (k == Kind.SCROLL) scrollLoop(my) else reelLoop(my) } catch (_: Exception) { end(my, "Auto mode mein dikkat aayi, band kar diya.") } }.apply { isDaemon = true; name = "auto-mode"; start() }
        return if (k == Kind.SCROLL) "Scroll mode on." else "Reel mode on."

    }

    fun stop() {
        gen++
        onceGen++
        kind = Kind.NONE
        pending = Kind.NONE
        pendingTs = null
        reelFallbackMs = null
    }

    private fun end(my: Int, msg: String) {
        if (gen != my) return
        gen++; kind = Kind.NONE
        try { Bus.say("Jarvis", msg) } catch (_: Exception) { }
    }

    private fun doOnce(acc: JarvisAccessibility, d: String, v: String): Boolean =
        if (kind == Kind.REEL) acc.swipe(if (v == "swipe") d else opposite(d)) else if (v == "swipe") acc.swipe(d) else acc.scroll(d)

    private fun manual(d: String, v: String): Boolean {
        val acc = JarvisAccessibility.instance ?: return false
        val ok = try { doOnce(acc, d, v) } catch (_: Exception) { false }
        manualReset = true
        return ok
    }

    /** One single scroll / swipe after the given time. */
    private fun once(ms: Long, d: String, v: String) {
        val my = ++onceGen
        Thread {
            var left = ms
            while (left > 0) { if (onceGen != my) return@Thread; Thread.sleep(minOf(100L, left)); left -= 100L }
            val acc = JarvisAccessibility.instance ?: return@Thread
            if (onceGen != my) return@Thread
            try { doOnce(acc, d, v) } catch (_: Exception) { }
            manualReset = true
        }.apply { isDaemon = true; name = "auto-once"; start() }
    }

    private fun wait(ms: Long, my: Int): Boolean {
        var left = ms
        while (left > 0) { if (gen != my) return false; Thread.sleep(minOf(100L, left)); left -= 100L }
        return gen == my
    }

    private fun screenOn(): Boolean = try { (JarvisApp.app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive } catch (_: Exception) { true }

    private fun isNeutral(p: String) = p.isEmpty() || p == JarvisApp.app.packageName || p == "com.android.systemui" || p.contains("launcher", true) || p.contains("inputmethod", true)

    /** The mode belongs to the app it was started in. Leaving it for more than 8 seconds stops the mode. */
    private fun appGate(acc: JarvisAccessibility, my: Int): Boolean {
        val p = acc.foregroundPkg()
        val now = SystemClock.elapsedRealtime()
        if (targetPkg.isEmpty()) {
            if (!isNeutral(p)) { targetPkg = p; leaveSince = 0L }
            else if (now - startedAt > 600_000L) end(my, "Koi app nahi khuli, isliye auto mode band kar diya.")
            return false
        }
        if (p == targetPkg) { leaveSince = 0L; return true }
        if (leaveSince == 0L) leaveSince = now
        if (now - leaveSince > 8000L) end(my, "App band ya chhod di gayi, isliye auto mode band kar diya.")
        return false
    }

    private fun scrollLoop(my: Int) {
        while (gen == my) {
            if (!wait(intervalMs, my)) return
            val acc = JarvisAccessibility.instance ?: run { end(my, "Accessibility band ho gayi, auto mode ruk gaya."); return }
            if (!screenOn()) continue
            if (!appGate(acc, my)) continue
            if (manualReset) { manualReset = false; continue }
            try { if (verb == "swipe") acc.swipe(dir) else acc.scroll(dir) } catch (_: Exception) { }
        }
    }

    private fun reelLoop(my: Int) {
        var lastSwipe = SystemClock.elapsedRealtime()
        var nearEndSince = 0L
        var lastProgress: Float? = null
        var progressBarSeen = false
        var progressHasAdvanced = false
        // Keep a short visual history. Comparing a single frame with the first frame
        // misses most reels because their opening and ending frames are rarely alike.
        val frameHistory = ArrayList<Pair<Long, Long>>()
        val visualPlayback = VisualPlaybackDetector()
        var lastHashAt = 0L
        val mediaEndDetector = MediaPlaybackEndDetector()
        var swipeFailures = 0
        var retryAt = 0L
        var nextSwipePending = false

        fun resetTracking(now: Long) {
            lastSwipe = now
            nearEndSince = 0L
            lastProgress = null
            progressBarSeen = false
            progressHasAdvanced = false
            frameHistory.clear()
            visualPlayback.reset()
            lastHashAt = 0L
            mediaEndDetector.reset()
            swipeFailures = 0
            retryAt = 0L
            nextSwipePending = false
        }

        while (gen == my) {
            if (!wait(250, my)) return
            val acc = JarvisAccessibility.instance ?: run { end(my, "Accessibility band ho gayi, auto mode ruk gaya."); return }
            var now = SystemClock.elapsedRealtime()
            if (!screenOn()) { resetTracking(now); continue }
            if (!appGate(acc, my)) { resetTracking(now); continue }
            if (manualReset) { manualReset = false; resetTracking(now); continue }
            val since = now - lastSwipe
            var done = since > 1200 && acc.adOnScreen()
            if (!done && since > 2500) {
                val labels = try { acc.appLabels(acc.foregroundPkg()) } catch (_: Exception) { emptyList() }
                done = labels.any { label ->
                    val s = label.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
                    s == "replay" || s == "watch again" || s == "replay video" ||
                        s == "video ended" || s == "video has ended"
                }
            }
            val p = if (done) null else acc.videoProgress()
            if (p != null) {
                // A real progress bar is the authoritative signal for this reel.
                // Never let audio gaps, a visually static frame, or a coincidental
                // repeated fingerprint override a still-playing progress bar.
                progressBarSeen = true
                val previous = lastProgress
                if (previous == null) {
                    lastProgress = p
                } else {
                    val delta = p - previous
                    if (delta >= 0.012f) progressHasAdvanced = true
                    if (delta <= -0.15f) {
                        progressHasAdvanced = false
                        nearEndSince = 0L
                    }
                    if (kotlin.math.abs(delta) >= 0.004f) lastProgress = p
                }
                // Completion is accepted only after observed forward progress and a
                // sustained near-end value; a stale/initial 100% bar cannot trigger it.
                if (progressHasAdvanced && p >= 0.985f && since >= 3_500L) {
                    if (nearEndSince == 0L) nearEndSince = now
                    if (now - nearEndSince >= 1_200L) done = true
                } else {
                    nearEndSince = 0L
                }
            }
            // No progress bar: use independent media/visual end signals. These
            // fallbacks are deliberately disabled as soon as a progress bar has
            // been observed for the current reel.
            if (!done && !progressBarSeen && since >= 1_500L &&
                mediaEndDetector.sample(now, acc.mediaAudioActive())) done = true
            if (!done && !progressBarSeen && since >= 1_000L && now - lastHashAt >= 350L) {
                val h = acc.frameHash()
                lastHashAt = SystemClock.elapsedRealtime()
                if (h != null) {
                    frameHistory.add(lastHashAt to h)
                    // A moving video that reaches a sustained end frame can finish without a progress bar.
                    if (visualPlayback.sample(lastHashAt, h)) done = true
                    // A loop is evidence of completion only after a longer observation
                    // window, with a stricter fingerprint match to avoid early false positives.
                    if (since >= 7_000L && ReelLoopDetector.hasRepeatedSequence(
                            frameHistory,
                            minimumGapMs = 6_000L,
                            maximumFrameDistance = 6,
                            minimumSequenceDiversity = 12,
                            timeOffsetToleranceMs = 500L
                        )) done = true
                    while (frameHistory.size > 240) frameHistory.removeAt(0)
                }
            }
            now = SystemClock.elapsedRealtime()
            // Never swipe a playing video merely because an internal watchdog expired.
            // A timer fallback is honored only when the user explicitly configured one.
            if (!done && reelFallbackMs?.let { now - lastSwipe >= it } == true) done = true
            if (done) nextSwipePending = true
            if (nextSwipePending && now >= retryAt) {
                val moved = try { acc.swipe(fingerDir()) } catch (e: Exception) {
                    android.util.Log.w("AutoMode", "Reel swipe failed", e)
                    false
                }
                if (moved) {
                    resetTracking(SystemClock.elapsedRealtime())
                } else {
                    swipeFailures++
                    if (swipeFailures >= REEL_MAX_SWIPE_FAILURES) {
                        end(my, "Agla reel swipe nahi ho paaya. Accessibility permission check karke dobara try kijiye.")
                        return
                    }
                    retryAt = now + REEL_SWIPE_RETRY_MS
                }
            }
        }
    }
}
