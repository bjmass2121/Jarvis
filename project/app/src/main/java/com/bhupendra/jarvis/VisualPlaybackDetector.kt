package com.bhupendra.jarvis

/**
 * Detects a visual end-frame only after meaningful motion was observed first.
 * A screen that is static from the beginning is never guessed to be finished.
 */
internal class VisualPlaybackDetector(
    private val minMotionBits: Int = 4,
    private val minimumMotionMs: Long = 1_800L,
    private val stillDurationMs: Long = 4_000L
) {
    private var previousHash: Long? = null
    private var lastMotionAt = 0L
    private var firstMotionAt = 0L
    private var sawMotion = false

    fun reset() {
        previousHash = null
        lastMotionAt = 0L
        firstMotionAt = 0L
        sawMotion = false
    }

    fun sample(atMs: Long, hash: Long): Boolean {
        val previous = previousHash
        previousHash = hash
        if (previous == null) return false
        if (java.lang.Long.bitCount(previous xor hash) >= minMotionBits) {
            if (!sawMotion) firstMotionAt = atMs
            sawMotion = true
            lastMotionAt = atMs
            return false
        }
        return sawMotion &&
            atMs - firstMotionAt >= minimumMotionMs &&
            atMs - lastMotionAt >= stillDurationMs
    }
}
