package app.storywire.player.ui.library

import app.storywire.model.Book
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryShelfTest {
    private fun book(id: String, played: Long?) = Book(
        id = id, title = id, author = "Anna", seriesName = "North Coast",
        seriesPosition = null, description = null, cover = null, totalDurationMs = 1000,
        parts = emptyList(), chapters = emptyList(), progress = null,
        addedAtMs = 1, lastPlayedAtMs = played,
    )

    private val books = listOf(book("First", 10), book("Unread", null), book("Latest", 20))

    @Test
    fun recentExcludesUnplayedBooksAndOrdersByLastPlay() {
        assertEquals(listOf(books[2], books[0]), libraryBooks(books, LibraryShelf.RECENT, emptySet(), ""))
    }

    @Test
    fun emptyDownloadsDoNotChangeAllBooks() {
        assertEquals(emptyList<Book>(), libraryBooks(books, LibraryShelf.DOWNLOADED, emptySet(), ""))
        assertEquals(books, libraryBooks(books, LibraryShelf.ALL, emptySet(), ""))
    }

    @Test
    fun searchRespectsTheSelectedShelfAndIgnoresCaseAndOuterSpaces() {
        for (query in listOf(" FIRST ", "anna", " coast ")) {
            assertEquals(listOf(books.first()), libraryBooks(books, LibraryShelf.DOWNLOADED, setOf("First"), query))
        }
    }
}
