package app.storywire.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNavigationTest {
    @Test
    fun speedButtonsMoveToTheNextFiveHundredthsIncludingOlderSavedSpeeds() {
        assertEquals(listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f), SPEED_PRESETS)
        assertEquals(150, adjacentSpeedHundredths(145, increase = true))
        assertEquals(140, adjacentSpeedHundredths(145, increase = false))
        assertEquals(150, adjacentSpeedHundredths(149, increase = true))
        assertEquals(145, adjacentSpeedHundredths(149, increase = false))
    }

    @Test
    fun overflowOffersBookmarksBeforeHistoryWhenABookIsLoaded() {
        assertEquals(
            listOf(PlayerOverflowAction.BOOKMARKS, PlayerOverflowAction.HISTORY,
                PlayerOverflowAction.AUDIO, PlayerOverflowAction.NOTES),
            playerOverflowActions(hasBook = true),
        )
    }

    @Test
    fun overflowIsEmptyWhenNothingIsPlaying() {
        assertTrue(playerOverflowActions(hasBook = false).isEmpty())
    }
}
