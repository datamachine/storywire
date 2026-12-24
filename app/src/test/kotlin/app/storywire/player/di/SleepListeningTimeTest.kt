package app.storywire.player.di

import org.junit.Assert.assertEquals
import org.junit.Test

class SleepListeningTimeTest {
    @Test
    fun countsPlayingIntervalsOnceAndIgnoresPausedTime() {
        var now = 0L
        val time = SleepListeningTime(playing = false) { now }
        now = 2_000L
        time.update(playing = true)
        now = 5_000L
        time.update(playing = true)
        now = 7_000L
        time.update(playing = false)
        now = 15_000L
        time.update(playing = true)
        now = 18_000L
        assertEquals(8_000L, time.finish())
    }
}
