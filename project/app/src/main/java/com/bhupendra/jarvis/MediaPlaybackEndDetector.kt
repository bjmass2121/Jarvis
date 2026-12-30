package com.bhupendra.jarvis

/**
 * Detects the end of audio-backed reels whose artwork may remain static.
 * Audio must be observed for a sustained period, then remain silent long
 * enough to distinguish the actual end from short gaps in music or speech.
 */
internal class MediaPlaybackEndDetector(
    private val minimumActiveMs: Long = 1_200L,
    private val silenceToEndMs: Long = 4_000L,
    private val activeGapToleranceMs: Long = 600L
) {
    private var activeSince = 0L
    private var lastActiveAt = 0L
    private var silentSince = 0L
    private var confirmedPlayback = false

    fun reset() {
        activeSince = 0L
        lastActiveAt = 0L
        silentSince = 0L
        confirmedPlayback = false
    }

    fun sample(nowMs: Long, active: Boolean): Boolean {
        if (active) {
            if (activeSince == 0L) activeSince = nowMs
            lastActiveAt = nowMs
            silentSince = 0L
            if (nowMs - activeSince >= minimumActiveMs) confirmedPlayback = true
            return false
        }

        if (!confirmedPlayback) {
            if (activeSince != 0L && nowMs - lastActiveAt > activeGapToleranceMs) {
                activeSince = 0L
                lastActiveAt = 0L
            }
            return false
        }

        if (silentSince == 0L) silentSince = nowMs
        return nowMs - silentSince >= silenceToEndMs
    }
}
