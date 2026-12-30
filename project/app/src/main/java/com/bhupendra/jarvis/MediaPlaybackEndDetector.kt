package com.bhupendra.jarvis

/**
 * Detects the end of audio-backed reels whose artwork may remain static.
 * Short pauses and speech/music gaps are common during playback. Require a
 * substantially longer quiet period after a confirmed active session before
 * treating audio inactivity as an end signal.
 */
internal class MediaPlaybackEndDetector(
    private val minimumActiveMs: Long = 1_500L,
    private val silenceToEndMs: Long = 5_000L
) {
    private var activeSince = 0L
    private var silentSince = 0L
    private var confirmedPlayback = false

    fun reset() {
        activeSince = 0L
        silentSince = 0L
        confirmedPlayback = false
    }

    fun sample(nowMs: Long, active: Boolean): Boolean {
        if (active) {
            if (activeSince == 0L) activeSince = nowMs
            silentSince = 0L
            if (nowMs - activeSince >= minimumActiveMs) confirmedPlayback = true
            return false
        }
        activeSince = 0L
        if (!confirmedPlayback) return false
        if (silentSince == 0L) silentSince = nowMs
        return nowMs - silentSince >= silenceToEndMs
    }
}
