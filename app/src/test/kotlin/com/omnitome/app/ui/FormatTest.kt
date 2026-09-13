package com.omnitome.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun remainingTimeUsesAnExplicitLeftLabel() {
        assertEquals("17:35 left", formatTimeLeft(0L, 17 * 60_000L + 35_000L))
        assertEquals("0:00 left", formatTimeLeft(20_000L, 10_000L))
    }
}
