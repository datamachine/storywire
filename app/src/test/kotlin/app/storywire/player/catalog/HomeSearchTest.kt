package app.storywire.player.catalog

import app.storywire.data.local.DeviceTitle
import app.storywire.data.local.IndexedSourceBook
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSearchTest {
    private fun device(title: String) = ListeningBook(
        LibraryTitle.Device(DeviceTitle(title, title, "Jane Writer", "West Coast", null, null)),
    )

    private fun remote(server: String): ListeningBook {
        val summary = SourceBookSummary(
            SourceBookRef(SourceAccount(server, "listener"), "books", "same-id"),
            "East of Eden", "John Steinbeck", null, null, narrators = listOf("Richard Poe"),
        )
        return ListeningBook(LibraryTitle.Remote(IndexedSourceBook(summary, server, "Books")))
    }

    @Test
    fun ranksTitlesAndPreservesSeparateServers() {
        val books = listOf(device("Northeast"), device("East"), remote("a"), remote("b"))
        assertEquals(listOf(books[1], books[2], books[3], books[0]), homeSearch(books, " EAST "))
        assertEquals(books.takeLast(2), homeSearch(books, "eden   steinbeck"))
        assertEquals(books.takeLast(2), homeSearch(books, "poe"))
        assertEquals(listOf(books[1], books[0]), homeSearch(books, "west coast"))
    }

    @Test
    fun excludesHiddenAndAbandonedTitlesAndIgnoresBlankQueries() {
        val visible = device("One")
        val books = listOf(
            visible,
            device("Two").copy(profile = BookProfile(hidden = true)),
            device("Three").copy(profile = BookProfile(abandoned = true)),
        )
        assertEquals(listOf(visible), homeSearch(books, "writer"))
        assertTrue(homeSearch(books, "  ").isEmpty())
        assertTrue(homeSearch(books, "not found").isEmpty())
    }
}
