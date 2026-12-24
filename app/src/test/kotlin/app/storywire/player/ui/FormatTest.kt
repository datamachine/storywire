package app.storywire.player.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun listeningEstimatesScaleWithSpeedAndClampAtCompletion() {
        assertEquals(90_000L, listeningTimeMs(135_000L, 1.5f))
        assertEquals(0L, listeningTimeMs(-1L, 0.75f))
        assertEquals(30_000L, listeningTimeMs(30_000L, Float.NaN))
        assertEquals(30_000L, listeningTimeMs(30_000L, 0f))
    }

    @Test
    fun remainingTimeUsesAnExplicitLeftLabel() {
        assertEquals("17:35 left", formatTimeLeft(0L, 17 * 60_000L + 35_000L))
        assertEquals("0:00 left", formatTimeLeft(20_000L, 10_000L))
        assertEquals("0:40 left at 1.5×", formatTimeLeft(0L, 60_000L, playbackSpeed = 1.5f))
        assertEquals("1:20 left at 0.75×", formatTimeLeft(0L, 60_000L, playbackSpeed = 0.75f))
    }

    @Test
    fun playbackSpeedsOmitTrailingZeroes() {
        assertEquals("1×", formatSpeed(1.0f))
        assertEquals("1.25×", formatSpeed(1.25f))
        assertEquals("0.75×", formatSpeed(0.75f))
        assertEquals("1.5×", formatSpeed(1.5f))
    }

    @Test
    fun bookMetadataUsesReadableDurationUnits() {
        assertEquals("17h 35m", formatDurationReadable((17 * 60 + 35) * 60_000L))
        assertEquals("42m", formatDurationReadable(42 * 60_000L))
        assertEquals("8s", formatDurationReadable(8_000L))
    }
}
