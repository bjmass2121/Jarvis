package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelLoopDetectorTest {
    private val sequence = listOf(0x0000L, 0xffffL, 0x0f0fL)

    @Test fun detectsARepeatedThreeFrameSequenceAfterMinimumGap() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2],
            8_000L to sequence[0], 9_000L to sequence[1], 10_000L to sequence[2]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun toleratesSmallPerceptualHashDifferences() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2],
            8_000L to sequence[0], 9_000L to (sequence[1] xor 0b11L), 10_000L to sequence[2]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsStaticOrNearStaticFrames() {
        val samples = listOf(0L to 7L, 1_000L to 7L, 2_000L to 7L, 8_000L to 7L, 9_000L to 7L, 10_000L to 7L)
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsSequencesBeforeMinimumGap() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2],
            7_999L to sequence[0], 8_999L to sequence[1], 9_999L to sequence[2]
        )
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsDifferentSequences() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2],
            8_000L to 0xaaaaL, 9_000L to 0x5555L, 10_000L to 0xf0f0L
        )
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun requiresAtLeastSixSamples() {
        assertFalse(ReelLoopDetector.hasRepeatedSequence(listOf(0L to 0L, 1L to 1L, 2L to 2L, 8_000L to 0L, 9_000L to 1L)))
    }
}
