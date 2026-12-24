package app.storywire.playback

import app.storywire.model.records.SavedPosition
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackObservationTest {
    @Test
    fun bufferingRemainsDistinctFromAnObservedPause() {
        val observation = PlaybackObservation(
            position = SavedPosition("record-1", "part-1", 1_000L, 1_000L, "layout-1"),
            isPlaying = false,
            playWhenReady = true,
            buffering = true,
            ended = false,
            stopped = false,
            reason = null,
        )

        assertTrue(observation.buffering)
        assertTrue(observation.playWhenReady)
        assertFalse(observation.isPlaying)
    }
}
