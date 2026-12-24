package app.storywire.player.ui.details

import app.storywire.model.PlaybackProgress
import app.storywire.playback.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookDetailsProgressTest {
    private val saved = PlaybackProgress("a", 5_000L, 40_000L, isComplete = false, updatedAtMs = 1L)
    private val active = PlaybackState.Idle.copy(
        isActive = true,
        isPlaying = true,
        wholeBookPositionMs = 20_000L,
        wholeBookDurationMs = 40_000L,
    )

    @Test
    fun activeBookFollowsLivePositionBeforeFirstSaveAndAfterPausedSeek() {
        assertEquals(0.5f, bookDetailsProgress("a", null, "a", active)!!.fraction)
        val paused = active.copy(isPlaying = false, wholeBookPositionMs = 0L)
        assertEquals(BookDetailsProgress(0L, 40_000L, isLive = true), bookDetailsProgress("a", saved, "a", paused))
    }

    @Test
    fun browsingAnotherBookOrDisconnectingUsesSavedProgress() {
        val expected = BookDetailsProgress(5_000L, 40_000L, isLive = false)
        assertEquals(expected, bookDetailsProgress("a", saved, "b", active))
        assertEquals(expected, bookDetailsProgress("a", saved, "a", PlaybackState.Idle))
        assertNull(bookDetailsProgress("a", null, "b", active))
        assertNull(bookDetailsProgress("a", saved.copy(isComplete = true), "b", active))
    }
}
