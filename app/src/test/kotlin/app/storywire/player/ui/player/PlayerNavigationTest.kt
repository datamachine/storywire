package app.storywire.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNavigationTest {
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
