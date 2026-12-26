package com.popcorntime.android.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchedDisplayTest {

    @Test
    fun `a legacy hide setting still hides`() {
        assertEquals(WatchedDisplay.HIDE, WatchedDisplay.resolve(storedKey = null, legacyHide = true))
    }

    @Test
    fun `without any setting watched titles are dimmed as before`() {
        assertEquals(WatchedDisplay.FADE, WatchedDisplay.resolve(null, null))
        assertEquals(WatchedDisplay.FADE, WatchedDisplay.resolve(null, false))
    }

    @Test
    fun `a stored choice beats the legacy setting`() {
        WatchedDisplay.entries.forEach { assertEquals(it, WatchedDisplay.resolve(it.name, true)) }
    }

    @Test
    fun `an unreadable choice falls back to the legacy setting`() {
        assertEquals(WatchedDisplay.HIDE, WatchedDisplay.resolve("BLUR", true))
        assertEquals(WatchedDisplay.FADE, WatchedDisplay.resolve("BLUR", null))
    }
}
