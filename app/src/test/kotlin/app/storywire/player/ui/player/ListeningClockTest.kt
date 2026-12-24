package app.storywire.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ListeningClockTest {
    @Test
    fun elapsedAndRemainingChangeTogetherAtFasterPlaybackSpeeds() {
        for (speed in listOf(1f, 1.35f, 2.05f)) {
            val end = 120_000L
            var previous = ListeningClock(0L, speed)
            for (position in 125L..90_000L step 125L) {
                val clock = ListeningClock(position, speed)
                val elapsedChanged = clock.elapsedMs(position) != previous.elapsedMs(position - 125L)
                val remainingChanged = clock.remainingMs(end - position) != previous.remainingMs(end - position + 125L)
                assertEquals("At $position ms and $speed×", remainingChanged, elapsedChanged)
                previous = clock
            }
        }
    }

    @Test
    fun slowPlaybackRepeatsElapsedSecondsAndPausedSeeksStayExact() {
        val slow = ListeningClock(1_250L, 0.75f)
        assertEquals(0L, slow.elapsedMs(1_250L))
        assertEquals(1_000L, ListeningClock(1_500L, 0.75f).elapsedMs(1_500L))
        assertEquals(1_250L, ListeningClock(1_250L, 0.75f, ticking = false).elapsedMs(1_250L))
    }

    @Test
    fun fractionalChapterBoundariesDoNotStaggerChapterAndBookTicks() {
        val chapterStart = 8_425L
        val chapterEnd = 72_817L
        val bookEnd = 327_383L
        for (speed in listOf(1f, 1.35f, 2.05f)) {
            val start = ListeningClock(chapterStart, speed)
            val gap = start.remainingMs(bookEnd - chapterStart) - start.remainingMs(chapterEnd - chapterStart)
            for (position in chapterStart until chapterEnd step 125L) {
                val clock = ListeningClock(position, speed)
                assertEquals(gap, clock.remainingMs(bookEnd - position) - clock.remainingMs(chapterEnd - position))
                assertEquals(8_000L, clock.elapsedMs(position) - clock.elapsedMs(position - chapterStart))
            }
        }
    }

    @Test
    fun finishTimeStaysStableAsPlaybackAdvancesWithinASecond() {
        val first = ListeningClock(0L, 1.35f)
        val next = ListeningClock(675L, 1.35f)
        assertEquals(59_900L, first.finishAtMs(49_900L, 13_500L))
        assertEquals(59_900L, next.finishAtMs(50_400L, 12_825L))
    }

    @Test
    fun speedChangesRemainingTimeAndSeekingPastTheEndClampsToZero() {
        val clock = ListeningClock(13_500L, 1.35f)
        assertEquals(10_000L, clock.remainingMs(13_500L))
        assertEquals(0L, clock.remainingMs(-500L))
    }
}
