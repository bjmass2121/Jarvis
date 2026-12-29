package com.bhupendra.jarvis

/**
 * Detects a reel restart by matching a short, ordered sequence of visual fingerprints.
 *
 * Screenshot sampling is not synchronized to playback. A loop can therefore return the
 * same frames at different sample indices. Match ordered frames with a nearly constant
 * time offset instead of requiring exact index-to-index alignment.
 */
internal object ReelLoopDetector {
    fun hasRepeatedSequence(
        samples: List<Pair<Long, Long>>,
        minimumGapMs: Long = 4_000L,
        maximumFrameDistance: Int = 10,
        minimumSequenceDiversity: Int = 8,
        timeOffsetToleranceMs: Long = 750L
    ): Boolean {
        val windowSize = 4
        if (samples.size < windowSize * 2) return false

        val currentStart = samples.size - windowSize
        val oldCount = currentStart
        val current = samples.subList(currentStart, samples.size)
        val old = samples.subList(0, currentStart)

        // Each plausible pair proposes a loop duration. A real repeated sequence
        // should produce at least three ordered matches with approximately that offset.
        for (oldIndex in old.indices) {
            for (currentIndex in current.indices) {
                val gap = current[currentIndex].first - old[oldIndex].first
                if (gap < minimumGapMs) continue
                if (java.lang.Long.bitCount(old[oldIndex].second xor current[currentIndex].second) > maximumFrameDistance) continue

                val candidateGap = gap
                val paths = Array(current.size) { Array(oldCount) { emptyList<Pair<Int, Int>>() } }
                var best = emptyList<Pair<Int, Int>>()

                for (ci in current.indices) {
                    for (oi in old.indices) {
                        val offset = current[ci].first - old[oi].first
                        if (offset < minimumGapMs ||
                            kotlin.math.abs(offset - candidateGap) > timeOffsetToleranceMs ||
                            java.lang.Long.bitCount(old[oi].second xor current[ci].second) > maximumFrameDistance
                        ) continue

                        var path = listOf(oi to ci)
                        for (pci in 0 until ci) {
                            for (poi in 0 until oi) {
                                val previous = paths[pci][poi]
                                if (previous.isNotEmpty() && previous.size + 1 > path.size) {
                                    path = previous + (oi to ci)
                                }
                            }
                        }
                        paths[ci][oi] = path
                        if (path.size > best.size) best = path
                    }
                }

                if (best.size >= windowSize - 1) {
                    val oldHashes = best.map { old[it.first].second }
                    val newHashes = best.map { current[it.second].second }
                    val oldDiversity = oldHashes.indices.maxOf { a ->
                        (a + 1 until oldHashes.size).maxOfOrNull { b ->
                            java.lang.Long.bitCount(oldHashes[a] xor oldHashes[b])
                        } ?: 0
                    }
                    val newDiversity = newHashes.indices.maxOf { a ->
                        (a + 1 until newHashes.size).maxOfOrNull { b ->
                            java.lang.Long.bitCount(newHashes[a] xor newHashes[b])
                        } ?: 0
                    }
                    if (oldDiversity >= minimumSequenceDiversity &&
                        newDiversity >= minimumSequenceDiversity
                    ) return true
                }
            }
        }
        return false
    }
}
