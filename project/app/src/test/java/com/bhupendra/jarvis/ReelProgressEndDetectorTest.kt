package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelProgressEndDetectorTest {
    @Test fun ignoresAProgressBarThatAppearsAlreadyComplete() {
        val detector = ReelProgressEndDetector()
        assertFalse(detector.sample(0L, 1.0f))
        assertFalse(detector.sample(500L, 1.0f))
        assertFalse(detector.sample(2_000L, 1.0f))
    }

    @Test fun requiresRealProgressAndStableCompletion() {
        val detector = ReelProgressEndDetector()
        assertFalse(detector.sample(0L, 0.0f))
        assertFalse(detector.sample(500L, 0.15f))
        assertFalse(detector.sample(1_000L, 0.35f))
        assertFalse(detector.sample(1_500L, 0.70f))
        assertFalse(detector.sample(2_000L, 0.99f))
        assertFalse(detector.sample(2_300L, 0.995f))
        assertTrue(detector.sample(2_800L, 0.995f))
    }

    @Test fun ignoresEarlyNearEndJumpAndDoesNotFinishBeforePlaybackAge() {
        val detector = ReelProgressEndDetector()
        assertFalse(detector.sample(0L, 0.10f))
        assertFalse(detector.sample(100L, 0.99f))
        assertFalse(detector.sample(300L, 0.995f))
        assertFalse(detector.sample(700L, 0.995f))
        assertFalse(detector.sample(1_000L, 0.995f))
    }

    @Test fun progressResetStartsANewPlaybackAttempt() {
        val detector = ReelProgressEndDetector()
        detector.sample(0L, 0.0f)
        detector.sample(500L, 0.2f)
        detector.sample(1_000L, 0.4f)
        assertFalse(detector.sample(1_500L, 0.1f))
        assertFalse(detector.sample(1_800L, 0.3f))
        assertFalse(detector.sample(2_100L, 0.5f))
    }

    @Test fun resetClearsPriorCompletionEvidence() {
        val detector = ReelProgressEndDetector()
        detector.sample(0L, 0.0f)
        detector.sample(500L, 0.2f)
        detector.sample(1_000L, 0.4f)
        detector.sample(1_500L, 0.99f)
        detector.sample(2_000L, 0.995f)
        assertFalse(detector.sample(2_500L, 0.995f))
        assertTrue(detector.sample(3_000L, 0.995f))
        detector.reset()
        assertFalse(detector.sample(3_000L, 1.0f))
    }
}
