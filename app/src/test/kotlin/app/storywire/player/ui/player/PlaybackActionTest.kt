package app.storywire.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackActionTest {
    @Test
    fun savedProgressWithoutActiveTransportUsesResumeListening() {
        assertEquals(
            PlaybackAction.Resume,
            playbackAction(
                isActive = false,
                isPlaying = false,
                isBuffering = false,
                hasError = false,
                hasSavedProgress = true,
            ),
        )
        assertEquals(
            "Resume listening",
            playbackActionLabel(false, false, false, false, true),
        )
    }

    @Test
    fun activeTransportUsesPauseAndBufferingAndErrorsHavePriority() {
        assertEquals(PlaybackAction.Pause, playbackAction(true, true, false, false, true))
        assertEquals(PlaybackAction.Loading, playbackAction(true, false, true, false, true))
        assertEquals(PlaybackAction.Retry, playbackAction(true, false, false, true, true))
    }

    @Test
    fun completedSavedProgressStartsFresh() {
        assertEquals("Play", playbackActionLabel(false, false, false, false, false))
    }
}
