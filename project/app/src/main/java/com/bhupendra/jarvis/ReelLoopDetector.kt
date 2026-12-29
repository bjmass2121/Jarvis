package com.bhupendra.jarvis

/**
 * Detects a repeated three-frame visual sequence when a video app exposes no accessible progress/end marker.
 * Samples are (elapsedRealtimeMillis, perceptualFrameHash) pairs.
 */
internal object ReelLoopDetector {
    fun hasRepeatedSequence(
        samples: List<Pair<Long, Long>>,
        minimumGapMs: Long = 8_000L,
        maximumFrameDistance: Int = 6,
        minimumSequenceDiversity: Int = 8
    ): Boolean {
        if (samples.size < 6) return false
        val currentStart = samples.size - 3
        for (oldStart in 0 until currentStart - 2) {
            val gap = samples[currentStart].first - samples[oldStart].first
            if (gap < minimumGapMs) continue
            val oldFrames = (0..2).map { samples[oldStart + it].second }
            val newFrames = (0..2).map { samples[currentStart + it].second }
            val oldDiversity = java.lang.Long.bitCount(oldFrames[0] xor oldFrames[2])
            val newDiversity = java.lang.Long.bitCount(newFrames[0] xor newFrames[2])
            if (oldDiversity < minimumSequenceDiversity || newDiversity < minimumSequenceDiversity) continue
            if ((0..2).all { java.lang.Long.bitCount(oldFrames[it] xor newFrames[it]) <= maximumFrameDistance }) return true
        }
        return false
    }
}
