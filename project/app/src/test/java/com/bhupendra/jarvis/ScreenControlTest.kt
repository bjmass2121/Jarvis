package com.bhupendra.jarvis

import org.junit.Assert.*
import org.junit.Test

class ScreenControlTest {
    @Test fun parsesScreenInspection() {
        assertSame(ScreenControl.Command.Read, ScreenControl.parse("read the screen"))
        assertSame(ScreenControl.Command.Read, ScreenControl.parse("screen pe kya hai"))
        assertSame(ScreenControl.Command.Read, ScreenControl.parse("show buttons on screen"))
        assertEquals(ScreenControl.Command.TapIndex(3), ScreenControl.parse("tap item 3"))
    }

    @Test fun parsesNavigation() {
        assertSame(ScreenControl.Command.Back, ScreenControl.parse("go back"))
        assertSame(ScreenControl.Command.Forward, ScreenControl.parse("go forward"))
    }

    @Test fun parsesTapAndLongPressTargets() {
        assertEquals("share", (ScreenControl.parse("tap on the Share button") as ScreenControl.Command.Tap).target)
        assertEquals("settings", (ScreenControl.parse("long press Settings") as ScreenControl.Command.LongPress).target)
        assertEquals("profile", (ScreenControl.parse("profile par tap") as ScreenControl.Command.Tap).target)
    }

    @Test fun parsesExplicitScreenToggleWithoutCapturingDeviceSettings() {
        val on = ScreenControl.parse("turn dark theme on in this app")
        assertEquals(ScreenControl.Command.Toggle("dark theme", true), on)
        val off = ScreenControl.parse("disable notifications")
        assertEquals(ScreenControl.Command.Toggle("notifications", false), off)
        assertEquals(ScreenControl.Command.Toggle("dark theme", true), ScreenControl.parse("turn on dark theme"))
        assertEquals(ScreenControl.Command.Toggle("dark theme", false), ScreenControl.parse("turn off dark theme"))
        assertEquals(ScreenControl.Command.Toggle("dark theme", true), ScreenControl.parse("set dark theme to on"))
        assertNull(ScreenControl.parse("turn wifi on"))
        assertNull(ScreenControl.parse("turn bluetooth off"))
    }

    @Test fun openRequiresExplicitForegroundAppContext() {
        assertEquals(ScreenControl.Command.Open("privacy settings"), ScreenControl.parse("open privacy settings in this app"))
        assertNull(ScreenControl.parse("open Instagram"))
        assertNull(ScreenControl.parse("search for cats"))
        assertEquals(ScreenControl.Command.Search("cats"), ScreenControl.parse("search this app for cats"))
    }
}
