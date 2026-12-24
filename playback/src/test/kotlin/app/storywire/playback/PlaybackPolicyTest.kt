package app.storywire.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPolicyTest {
    @Test
    fun contextRewindUsesTheApprovedBreakThresholds() {
        assertEquals(0L, PlaybackPolicy.rewindForPause(4 * 60_000L + 59_999L))
        assertEquals(10_000L, PlaybackPolicy.rewindForPause(5 * 60_000L))
        assertEquals(10_000L, PlaybackPolicy.rewindForPause(59 * 60_000L + 59_999L))
        assertEquals(30_000L, PlaybackPolicy.rewindForPause(60 * 60_000L))
        assertEquals(30_000L, PlaybackPolicy.rewindForPause(24 * 60 * 60_000L - 1L))
        assertEquals(60_000L, PlaybackPolicy.rewindForPause(24 * 60 * 60_000L))
    }

    @Test
    fun contextRewindIgnoresMissingOrNegativeBreaks() {
        assertEquals(0L, PlaybackPolicy.rewindForPause(-1L))
        assertEquals(0L, PlaybackPolicy.rewindForPause(Long.MIN_VALUE))
    }

    @Test
    fun contextRewindResumeRequiresAnEligibleBreak() {
        assertEquals(10_000L, PlaybackPolicy.contextRewindAmount(5 * 60_000L, true, false, false))
        assertEquals(0L, PlaybackPolicy.contextRewindAmount(5 * 60_000L, false, false, false))
        assertEquals(0L, PlaybackPolicy.contextRewindAmount(5 * 60_000L, true, true, false))
        assertEquals(0L, PlaybackPolicy.contextRewindAmount(5 * 60_000L, true, false, true))
    }
}
