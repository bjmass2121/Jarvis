package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualPlaybackDetectorTest {
    @Test fun detectsSustainedEndFrameAfterMotion() {
        val detector = VisualPlaybackDetector(stillDurationMs = 1_300L, minimumStillSamples = 2)
        assertFalse(detector.sample(0L, 0L))
        assertFalse(detector.sample(500L, -1L))
        assertFalse(detector.sample(1_000L, 0L))
        assertFalse(detector.sample(1_500L, -1L))
        assertFalse(detector.sample(2_000L, -1L))
        assertTrue(detector.sample(3_000L, -1L))
    }

    @Test fun transientStillFrameDoesNotTriggerAfterOnlyThreeSeconds() {
        val detector = VisualPlaybackDetector(stillDurationMs = 5_000L, minimumStillSamples = 6)
        assertFalse(detector.sample(0L, 0L))
        assertFalse(detector.sample(500L, -1L))
        for (i in 2..9) assertFalse(detector.sample(i * 500L, -1L))
    }

    @Test fun staticMusicArtworkIsNotMistakenForAnEndFrame() {
        val detector = VisualPlaybackDetector()
        repeat(20) { i -> assertFalse(detector.sample(i * 500L, 0x1234L)) }
    }

    @Test fun continuousMotionDoesNotTriggerEnd() {
        val detector = VisualPlaybackDetector(stillDurationMs = 1_000L, minimumStillSamples = 2)
        repeat(20) { i -> assertFalse(detector.sample(i * 500L, if (i % 2 == 0) 0L else -1L)) }
    }

    @Test fun resetRequiresMotionAgain() {
        val detector = VisualPlaybackDetector(stillDurationMs = 1_000L)
        detector.sample(0L, 0L)
        detector.sample(500L, -1L)
        detector.reset()
        repeat(8) { i -> assertFalse(detector.sample(2_000L + i * 500L, 0L)) }
    }
}
