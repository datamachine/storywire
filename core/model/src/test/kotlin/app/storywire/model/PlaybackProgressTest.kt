package app.storywire.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressTest {

    @Test
    fun progressHasStartedWhenWholeBookPositionIsPositive() {
        assertTrue(progress(positionMs = 1L).hasStarted)
    }

    @Test
    fun progressHasStartedWhenLaterPartIsSelectedAtZeroOffset() {
        assertTrue(progress(partIndex = 1).hasStarted)
    }

    @Test
    fun progressHasStartedWhenPartPositionIsPositive() {
        assertTrue(progress(partPositionMs = 1L).hasStarted)
    }

    @Test
    fun progressHasNotStartedAtInitialPosition() {
        assertFalse(progress().hasStarted)
        assertFalse(progress(partIndex = 0, partPositionMs = 0L).hasStarted)
    }

    private fun progress(
        positionMs: Long = 0L,
        partIndex: Int? = null,
        partPositionMs: Long? = null,
    ) = PlaybackProgress(
        bookId = "book",
        positionMs = positionMs,
        durationMs = 1_000L,
        isComplete = false,
        updatedAtMs = 0L,
        partIndex = partIndex,
        partPositionMs = partPositionMs,
    )
}
