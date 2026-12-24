package app.storywire.player.ui.player

import app.storywire.data.local.SleepPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepRecoveryDialogTest {
    @Test
    fun recoveryCrossesPartsAndStopsAtBookStart() {
        val stop = SleepPosition(2, 60_000L)
        val durations = listOf(240_000L, 120_000L, 180_000L)
        assertEquals(SleepPosition(0, 120_000L), rewindFromStop(stop, durations, 300_000L))
        assertEquals(SleepPosition(0, 0L), rewindFromStop(stop, durations, 600_000L))
    }

    @Test
    fun recoveryDoesNotGuessAnUnknownPartLength() {
        val stop = SleepPosition(1, 360_000L)
        val durations = listOf(-1L, -1L)
        assertEquals(SleepPosition(1, 60_000L), rewindFromStop(stop, durations, 300_000L))
        assertNull(rewindFromStop(stop, durations, 600_000L))
    }
}
