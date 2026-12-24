package app.storywire.player.di

import org.junit.Assert.assertEquals
import org.junit.Test

class ContextRewindResumeTest {
    @Test
    fun savedResumePositionMovesBackAfterAnEligibleBreak() {
        assertEquals(
            90_000L,
            contextRewindResumePosition(
                positionMs = 120_000L,
                durationMs = 300_000L,
                lastPlayedAtMs = 0L,
                nowMs = 60 * 60_000L,
                enabled = true,
                explicitPosition = false,
            ),
        )
    }

    @Test
    fun explicitPositionAndDisabledSettingRemainUnchanged() {
        assertEquals(120_000L, contextRewindResumePosition(120_000L, 300_000L, 0L, 60 * 60_000L, true, true))
        assertEquals(120_000L, contextRewindResumePosition(120_000L, 300_000L, 0L, 60 * 60_000L, false, false))
    }
}
