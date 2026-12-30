package com.bhupendra.jarvis

/**
 * Detects the end of audio-backed reels whose artwork may remain static.
 * A brief audio gap is ignored; audio must first remain active long enough
 * to be considered a real playback session, then remain silent to signal end.
 */
internal class MediaPlaybackEndDetector(
    private val minimumActiveMs: Long = 900L,
    private val silenceToEndMs: Long = 2_200L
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
