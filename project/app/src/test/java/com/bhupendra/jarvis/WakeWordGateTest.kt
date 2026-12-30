package com.bhupendra.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordGateTest {
    @Test fun acceptsOnlyTheTwoRequestedWakeWordSpellings() {
        assertTrue(WakeWordGate.isWake("Jarvis"))
        assertTrue(WakeWordGate.isWake("JAVIS"))
        assertTrue(WakeWordGate.isWake("  jarvis  "))
        assertFalse(WakeWordGate.isWake("travis"))
        assertFalse(WakeWordGate.isWake("harvest"))
        assertFalse(WakeWordGate.isWake("service"))
        assertFalse(WakeWordGate.isWake("marvin"))
        assertFalse(WakeWordGate.isWake("garbage"))
        assertFalse(WakeWordGate.isWake("nervous"))
        assertFalse(WakeWordGate.isWake("hey jarvis"))
        assertFalse(WakeWordGate.isWake(""))
    }
}