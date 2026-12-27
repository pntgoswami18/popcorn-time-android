package com.popcorntime.android.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class StepFontSizeTest {
    @Test
    fun `steps by 25 percent within the limits`() {
        assertEquals(1.25f, stepFontSize(1f, 1), 0f)
        assertEquals(0.75f, stepFontSize(1f, -1), 0f)
        assertEquals(2f, stepFontSize(2f, 1), 0f)
        assertEquals(0.5f, stepFontSize(0.5f, -1), 0f)
    }

    @Test
    fun `an inexact saved size snaps to a step`() {
        assertEquals(1.5f, stepFontSize(1.2500001f, 1), 0f)
    }
}
