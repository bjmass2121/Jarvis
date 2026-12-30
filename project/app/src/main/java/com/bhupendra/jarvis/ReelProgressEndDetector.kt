package com.bhupendra.jarvis

/**
 * Accepts a progress bar as playback evidence only after it has visibly advanced.
 * A stale/foreign seek bar that starts near 100% cannot finish a reel.
 * Completion is latched until the next reel resets this detector.
 */
internal class ReelProgressEndDetector(
    private val minimumPlaybackMs: Long = 1_800L,
    private val endStableMs: Long = 450L,
    private val completionThreshold: Float = 0.985f
) {
    private var startedAt = 0L
    private var previous: Float? = null
    private var maximum = 0f
    private var advances = 0
    private var nearEndSince = 0L
    private var sawPlayback = false
    private var completed = false

    fun reset() {
        startedAt = 0L
        previous = null
        maximum = 0f
        advances = 0
        nearEndSince = 0L
        sawPlayback = false
        completed = false
    }

    fun sample(nowMs: Long, progress: Float): Boolean {
        if (completed || !progress.isFinite() || progress !in 0f..1f) return completed
        val old = previous
        previous = progress

        // A bar first seen near the end is not proof that this reel has played.
        if (!sawPlayback) {
            if (progress >= 0.90f) return false
            if (startedAt == 0L) startedAt = nowMs
            if (old != null && progress > old + 0.012f) advances++
            if (old != null && progress < old - 0.08f) {
                // A seek/restart is a new playback attempt, not completion.
                startedAt = nowMs
                advances = 0
                maximum = progress
            }
            maximum = maxOf(maximum, progress)
            if (advances >= 2 && maximum >= 0.08f) sawPlayback = true
            return false
        }

        if (progress < maximum - 0.08f) {
            // Progress reset/seek: clear completion candidate and follow the new run.
            startedAt = nowMs
            maximum = progress
            nearEndSince = 0L
            advances = 0
            sawPlayback = false
            return false
        }
        if (progress > maximum + 0.012f) {
            maximum = progress
            advances++
        }

        if (progress >= completionThreshold && nowMs - startedAt >= minimumPlaybackMs) {
            if (nearEndSince == 0L) nearEndSince = nowMs
            if (nowMs - nearEndSince >= endStableMs) {
                completed = true
                return true
            }
        } else {
            nearEndSince = 0L
        }
        return false
    }
}
