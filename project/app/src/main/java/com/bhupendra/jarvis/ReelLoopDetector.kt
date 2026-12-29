package com.bhupendra.jarvis

/**
 * Detects a reel restart by matching an ordered sequence of visual fingerprints.
 *
 * Sampling is not synchronized with playback, so the same frames can arrive at
 * different sample indices. A loop is accepted when at least three varied frames
 * match in order and share approximately the same time offset.
 */
internal object ReelLoopDetector {
    private data class PathNode(
        val oldIndex: Int,
        val currentIndex: Int,
        val previous: PathNode?
    ) {
        val size: Int = (previous?.size ?: 0) + 1
    }

    fun hasRepeatedSequence(
        samples: List<Pair<Long, Long>>,
        minimumGapMs: Long = 4_000L,
        maximumFrameDistance: Int = 10,
        minimumSequenceDiversity: Int = 8,
        timeOffsetToleranceMs: Long = 750L
    ): Boolean {
        val windowSize = 4
        if (samples.size < windowSize * 2 || minimumGapMs < 0L ||
            maximumFrameDistance < 0 || timeOffsetToleranceMs < 0L
        ) return false

        val currentStart = samples.size - windowSize
        val old = samples.subList(0, currentStart)
        val current = samples.subList(currentStart, samples.size)

        // Deduplicate proposed offsets. This keeps the matching work bounded even
        // when the history contains many near-identical frames.
        val candidateOffsets = HashSet<Long>()
        for (oldSample in old) {
            for (currentSample in current) {
                val offset = currentSample.first - oldSample.first
                if (offset < minimumGapMs) continue
                if (java.lang.Long.bitCount(oldSample.second xor currentSample.second) <= maximumFrameDistance) {
                    candidateOffsets.add(offset)
                }
            }
        }
        if (candidateOffsets.isEmpty()) return false

        for (candidateOffset in candidateOffsets) {
            // dp[oi] is the longest valid ordered match ending at old[oi]
            // using only already-processed current samples.
            var dp = arrayOfNulls<PathNode>(old.size)

            for (ci in current.indices) {
                val next = dp.copyOf()
                var bestPrefix: PathNode? = null

                for (oi in old.indices) {
                    if (oi > 0) {
                        val previous = dp[oi - 1]
                        if (previous != null && (bestPrefix == null || previous.size > bestPrefix.size)) {
                            bestPrefix = previous
                        }
                    }

                    val offset = current[ci].first - old[oi].first
                    if (offset < minimumGapMs ||
                        kotlin.math.abs(offset - candidateOffset) > timeOffsetToleranceMs ||
                        java.lang.Long.bitCount(old[oi].second xor current[ci].second) > maximumFrameDistance
                    ) continue

                    val candidate = PathNode(oi, ci, bestPrefix)
                    val existing = next[oi]
                    if (existing == null || candidate.size > existing.size) next[oi] = candidate
                }
                dp = next
            }

            val best = dp.filterNotNull().maxByOrNull { it.size } ?: continue
            if (best.size < windowSize - 1) continue

            val oldHashes = ArrayList<Long>(best.size)
            val newHashes = ArrayList<Long>(best.size)
            var node: PathNode? = best
            while (node != null) {
                oldHashes.add(old[node.oldIndex].second)
                newHashes.add(current[node.currentIndex].second)
                node = node.previous
            }

            if (maxPairwiseDistance(oldHashes) >= minimumSequenceDiversity &&
                maxPairwiseDistance(newHashes) >= minimumSequenceDiversity
            ) return true
        }
        return false
    }

    private fun maxPairwiseDistance(hashes: List<Long>): Int {
        var maximum = 0
        for (i in hashes.indices) {
            for (j in i + 1 until hashes.size) {
                maximum = maxOf(maximum, java.lang.Long.bitCount(hashes[i] xor hashes[j]))
            }
        }
        return maximum
    }
}
