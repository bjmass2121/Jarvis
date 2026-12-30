package com.bhupendra.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FastStatusTest {
    @Test fun classifiesCommonInstantStatusQuestions() {
        assertEquals(FastStatus.Kind.BATTERY, FastStatus.classify("Battery kitni hai?"))
        assertEquals(FastStatus.Kind.BATTERY, FastStatus.classify("Is the phone charging?"))
        assertEquals(FastStatus.Kind.TIME, FastStatus.classify("What time is it?"))
        assertEquals(FastStatus.Kind.DATE, FastStatus.classify("Aaj ki date kya hai?"))
        assertEquals(FastStatus.Kind.STORAGE, FastStatus.classify("How much storage is free?"))
        assertEquals(FastStatus.Kind.MEMORY, FastStatus.classify("How much RAM is available?"))
        assertEquals(FastStatus.Kind.TEMPERATURE, FastStatus.classify("Battery temperature kya hai?"))
        assertEquals(FastStatus.Kind.NETWORK, FastStatus.classify("Is internet connected?"))
        assertEquals(FastStatus.Kind.NETWORK, FastStatus.classify("WiFi status batao"))
    }

    @Test fun doesNotCaptureNormalConversationOrCommands() {
        assertNull(FastStatus.classify("Open YouTube"))
        assertNull(FastStatus.classify("Explain battery chemistry"))
        assertNull(FastStatus.classify("Play my favourite song"))
        assertNull(FastStatus.classify(""))
    }
}
