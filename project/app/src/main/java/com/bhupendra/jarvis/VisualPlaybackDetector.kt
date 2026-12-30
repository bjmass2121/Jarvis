package com.bhupendra.jarvis

/**
 * Detects a video end-frame only after real motion was observed and then remains
 * stable across several consecutive samples. A screen static from the beginning
 * is never guessed to be finished.
 */
internal class VisualPlaybackDetector(
    private val minMotionBits: Int = 4,
    private val minimumMotionMs: Long = 1_200L,
    private val stillDurationMs: Long = 3_000L,
    private val minimumStillSamples: Int = 6
) {
    private var previousHash: Long? = null
    private var lastMotionAt = 0L
    private var firstMotionAt = 0L
    private var sawMotion = false
    private var stillSamples = 0

    fun reset() {
        previousHash = null
        lastMotionAt = 0L
        firstMotionAt = 0L
        sawMotion = false
        stillSamples = 0
    }

    fun sample(atMs: Long, hash: Long): Boolean {
        val previous = previousHash
        previousHash = hash
        if (previous == null) return false
        if (java.lang.Long.bitCount(previous xor hash) >= minMotionBits) {
            if (!sawMotion) firstMotionAt = atMs
            sawMotion = true
            lastMotionAt = atMs
            stillSamples = 0
            return false
        }
        if (!sawMotion) return false
        stillSamples++
        return atMs - firstMotionAt >= minimumMotionMs &&
            atMs - lastMotionAt >= stillDurationMs &&
            stillSamples >= minimumStillSamples
    }
}
