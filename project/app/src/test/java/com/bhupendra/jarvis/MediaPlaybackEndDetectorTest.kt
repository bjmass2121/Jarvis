package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlaybackEndDetectorTest {
    @Test fun detectsAudioBackedStaticReelAfterSustainedSilence() {
        val detector = MediaPlaybackEndDetector(minimumActiveMs = 500L, silenceToEndMs = 1_000L)
        assertFalse(detector.sample(100L, true))
        assertFalse(detector.sample(700L, true))
        assertFalse(detector.sample(800L, false))
        assertFalse(detector.sample(1_500L, false))
        assertTrue(detector.sample(1_900L, false))
    }

    @Test fun ignoresShortAudioGapsDuringPlayback() {
        val detector = MediaPlaybackEndDetector(minimumActiveMs = 500L, silenceToEndMs = 1_000L)
        assertFalse(detector.sample(100L, true))
        assertFalse(detector.sample(700L, true))
        assertFalse(detector.sample(900L, false))
        assertFalse(detector.sample(1_100L, true))
        assertFalse(detector.sample(1_700L, true))
    }

    @Test fun ignoresLongerMidVideoAudioPause() {
        val detector = MediaPlaybackEndDetector(minimumActiveMs = 500L, silenceToEndMs = 5_000L)
        assertFalse(detector.sample(100L, true))
        assertFalse(detector.sample(700L, true))
        assertFalse(detector.sample(1_000L, false))
        assertFalse(detector.sample(5_900L, false))
        assertTrue(detector.sample(6_000L, false))
    }

    @Test fun staticScreenWithoutObservedAudioDoesNotTrigger() {
        val detector = MediaPlaybackEndDetector()
        repeat(20) { i -> assertFalse(detector.sample(500L + i * 250L, false)) }
    }

    @Test fun resetClearsPreviousPlaybackState() {
        val detector = MediaPlaybackEndDetector(minimumActiveMs = 500L, silenceToEndMs = 1_000L)
        detector.sample(100L, true)
        detector.sample(700L, true)
        detector.reset()
        assertFalse(detector.sample(2_000L, false))
    }
}
