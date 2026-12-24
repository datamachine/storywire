package app.storywire.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningWidgetTest {
    @Test
    fun labelsDescribeControlsWhenIdle() {
        val labels = listeningWidgetLabels(
            backMs = 15_000L,
            forwardMs = 30_000L,
            isPlaying = false,
            timerMs = 0L,
            favoriteMinutes = 15,
        )

        assertEquals(listOf("−15", "Play", "+30", "Mark", "15 min"), labels.map { it.text })
        assertEquals("Skip back 15 seconds", labels[0].description)
        assertEquals("Start playback", labels[1].description)
        assertEquals("Skip forward 30 seconds", labels[2].description)
        assertEquals("Add bookmark", labels[3].description)
        assertEquals("Start a 15 minute sleep timer", labels[4].description)
    }

    @Test
    fun labelsShowPauseAndActiveCountdown() {
        val labels = listeningWidgetLabels(
            backMs = 30_000L,
            forwardMs = 30_000L,
            isPlaying = true,
            timerMs = 61_000L,
            favoriteMinutes = 15,
        )

        assertEquals("Pause", labels[1].text)
        assertEquals("Pause playback", labels[1].description)
        assertEquals("1:01", labels[4].text)
        assertEquals("Sleep timer 1:01 remaining", labels[4].description)
    }
}
