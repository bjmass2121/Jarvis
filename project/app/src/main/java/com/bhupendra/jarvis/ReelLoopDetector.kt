package com.bhupendra.jarvis

/**
 * Detects a reel that has restarted by matching a short sequence of visual fingerprints.
 *
 * A fixed three-frame/exact-phase comparison is brittle: sampling is not synchronized to
 * video playback, and short reels can loop before an eight-second minimum gap. Compare a
 * four-sample window instead, tolerate one imperfect frame, and require visible motion so
 * a static screen cannot be mistaken for a completed reel.
 *
 * Samples are (elapsedRealtimeMillis, perceptualFrameHash) pairs.
 */
internal object ReelLoopDetector {
    fun hasRepeatedSequence(
        samples: List<Pair<Long, Long>>,
        minimumGapMs: Long = 4_000L,
        maximumFrameDistance: Int = 10,
        minimumSequenceDiversity: Int = 8
    ): Boolean {
        val windowSize = 4
        if (samples.size < windowSize * 2) return false

        val currentStart = samples.size - windowSize
        val current = samples.subList(currentStart, samples.size).map { it.second }

        for (oldStart in 0..(currentStart - windowSize)) {
            if (samples[currentStart].first - samples[oldStart].first < minimumGapMs) continue
            val previous = samples.subList(oldStart, oldStart + windowSize).map { it.second }

            // A real moving reel should change its fingerprint across the window.
            val oldDiversity = (0 until windowSize).maxOf { a ->
                (a + 1 until windowSize).maxOfOrNull { b ->
                    java.lang.Long.bitCount(previous[a] xor previous[b])
                } ?: 0
            }
            val newDiversity = (0 until windowSize).maxOf { a ->
                (a + 1 until windowSize).maxOfOrNull { b ->
                    java.lang.Long.bitCount(current[a] xor current[b])
                } ?: 0
            }
            if (oldDiversity < minimumSequenceDiversity || newDiversity < minimumSequenceDiversity) continue

            val matchingFrames = (0 until windowSize).count { index ->
                java.lang.Long.bitCount(previous[index] xor current[index]) <= maximumFrameDistance
            }
            if (matchingFrames >= windowSize - 1) return true
        }
        return false
    }
}
