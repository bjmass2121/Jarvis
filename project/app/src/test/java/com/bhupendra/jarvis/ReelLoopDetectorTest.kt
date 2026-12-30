package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelLoopDetectorTest {
    private val sequence = listOf(0L, -1L, -6_148_914_691_236_517_206L, 6_148_914_691_236_517_205L)

    @Test fun detectsARepeatedShortReelLoopAfterFourSeconds() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2], 3_000L to sequence[3],
            4_500L to sequence[0], 5_500L to sequence[1], 6_500L to sequence[2], 7_500L to sequence[3]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun toleratesOneUnstableFrameInRepeatedSequence() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2], 3_000L to sequence[3],
            5_000L to sequence[0], 6_000L to (sequence[1] xor 0b11L),
            7_000L to 0x0f0fL, 8_000L to sequence[3]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun detectsLoopWhenSamplingPhaseShiftsByHalfASecond() {
        // The repeated visual sequence is sampled 500 ms out of phase.
        // Its matched B/C/D frames are still at least four seconds apart.
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2], 3_000L to sequence[3],
            5_500L to sequence[1], 6_500L to sequence[2], 7_500L to sequence[3], 8_500L to sequence[0]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsStaticOrNearStaticFrames() {
        val samples = (0..7).map { it * 1_000L to 7L }
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsMostlyStaticSequenceWithOneTransientFrame() {
        val samples = listOf(
            0L to 7L, 1_000L to 7L, 2_000L to 7L, 3_000L to 7L,
            5_000L to 7L, 6_000L to -1L, 7_000L to 7L, 8_000L to 7L
        )
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun detectsShorterLoopWithThreeSecondGap() {
        val samples = listOf(
            0L to sequence[0], 500L to sequence[1], 1_000L to sequence[2], 1_500L to sequence[3],
            3_000L to sequence[0], 3_500L to sequence[1], 4_000L to sequence[2], 4_500L to sequence[3]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsSequencesBeforeMinimumGap() {
        val samples = listOf(
            0L to sequence[0], 500L to sequence[1], 1_000L to sequence[2], 1_500L to sequence[3],
            2_499L to sequence[0], 2_999L to sequence[1], 3_499L to sequence[2], 3_999L to sequence[3]
        )
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun rejectsDifferentSequences() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2], 3_000L to sequence[3],
            // Signed Long equivalents keep these unrelated fingerprints at high Hamming distance.
            5_000L to -6_148_914_691_236_517_206L,
            6_000L to 6_148_914_691_236_517_205L,
            7_000L to 3_689_348_814_741_910_323L,
            8_000L to -3_689_348_814_741_910_324L
        )
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun detectsARepeatedSequenceAfterOnePlaybackCycle() {
        val samples = listOf(
            0L to sequence[0], 500L to sequence[1], 1_000L to sequence[2],
            3_000L to sequence[0], 3_500L to sequence[1], 4_000L to sequence[2]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun requiresSixSamplesForAThreeFrameMatch() {
        assertFalse(ReelLoopDetector.hasRepeatedSequence(
            listOf(0L to sequence[0], 500L to sequence[1], 1_000L to sequence[2],
                3_000L to sequence[0], 3_500L to sequence[1])
        ))
    }
    @Test fun rejectsMatchingFramesWhenTheirOrderIsReversed() {
        val samples = listOf(
            0L to sequence[0], 1_000L to sequence[1], 2_000L to sequence[2], 3_000L to sequence[3],
            5_000L to sequence[3], 6_000L to sequence[2], 7_000L to sequence[1], 8_000L to sequence[0]
        )
        assertFalse(ReelLoopDetector.hasRepeatedSequence(samples))
    }

    @Test fun handlesLongHistoryWithoutChangingTheResult() {
        val prefix = mutableListOf(
            0L to sequence[0], 1_000L to sequence[1],
            2_000L to sequence[2], 3_000L to sequence[3]
        )
        for (index in 4 until 161) {
            prefix.add(index * 1_000L to (index.toLong() * 0x1234_5678L))
        }
        val repeated = listOf(
            165_000L to sequence[0], 166_000L to sequence[1],
            167_000L to sequence[2], 168_000L to sequence[3]
        )
        assertTrue(ReelLoopDetector.hasRepeatedSequence(prefix + repeated))
    }

}
