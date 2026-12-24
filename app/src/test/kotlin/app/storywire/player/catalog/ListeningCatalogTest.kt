package app.storywire.player.catalog

import app.storywire.data.local.IndexedSourceBook
import app.storywire.data.local.db.ListeningState
import app.storywire.model.source.*
import org.junit.Assert.*
import org.junit.Test

class ListeningCatalogTest {
    private fun book(n: Int, played: Boolean = false, finished: Boolean = false, user: String = "listener"): ListeningBook {
        val summary = SourceBookSummary(
            SourceBookRef(SourceAccount("server", user), "lib", n.toString()), "Book $n", "Writer", "Saga", n.toDouble(),
            narrators = listOf("Reader", "READER", "Co-reader"), collections = listOf("Box set"),
            durationMs = n * 3_600_000L, releaseYear = 2000 + n,
        )
        val item = LibraryTitle.Remote(IndexedSourceBook(summary, "Server", "Library"))
        return ListeningBook(item, ListeningState(item.id, if (played || finished) n.toLong() else null, 0, finished, played, n == 8))
    }

    @Test fun nextBookUsesNumericPositionAndDoesNotCrossAccounts() {
        val seven = book(7, finished = true)
        val eight = book(8)
        assertEquals(listOf(eight), nextBooks(listOf(book(10), eight, seven, book(1))))
        assertTrue(nextBooks(listOf(seven, book(8, user = "other"))).isEmpty())
        assertTrue(nextBooks(listOf(seven, book(8, played = true), book(9))).isEmpty())
    }

    @Test fun viewsCountEachBookOncePerLabelAndRespectFilters() {
        val books = listOf(book(7, finished = true), book(8), book(9))
        fun groups(view: BookView, filter: Selection = Selection.ALL) =
            browse(books, RemoteBrowseFilter.All, view, null, "", filter, Order.DEFAULT).groups
        assertEquals(listOf(3, 3), groups(BookView.NARRATORS).map { it.bookCount })
        assertEquals(2, groups(BookView.COLLECTIONS, Selection.UNPLAYED).single().bookCount)
        assertEquals("2008", groups(BookView.YEAR, Selection.OFFLINE).single().name)
        assertEquals("5–10 hours", groups(BookView.DURATION).single().name)
        assertEquals("2009", groups(BookView.YEAR).first().name)
    }

    @Test fun savedListsAndRecommendationsDoNotChangeHistory() {
        val done = book(7, finished = true)
        val next = book(8).copy(queued = 1, favorite = true)
        val later = book(9).copy(queued = 0)
        val all = listOf(done, next, later)
        assertEquals(listOf(later, next), shelfBooks(all, BookView.LATER))
        assertEquals(listOf(next), shelfBooks(all, BookView.FAVORITES))
        assertEquals(listOf(done), shelfBooks(all, BookView.HISTORY))
        assertEquals(listOf(later, next), shelfBooks(all, BookView.MORE))
        assertTrue(shelfBooks(all, BookView.REDISCOVER).isEmpty())
        assertEquals(listOf(next, later), browse(all, RemoteBrowseFilter.All, BookView.NARRATORS,
            "reader", "Box set", Selection.UNPLAYED, Order.SHORT).titles)
    }

    @Test
    fun durationBandsUseExclusiveUpperBoundsAndKeepUnknownLast() {
        assertEquals(DurationBand.UNKNOWN, DurationBand.forDuration(null))
        assertEquals(DurationBand.UNKNOWN, DurationBand.forDuration(-1L))
        assertEquals(DurationBand.UNDER_ONE, DurationBand.forDuration(3_599_999L))
        assertEquals(DurationBand.SHORT, DurationBand.forDuration(3_600_000L))
        val groups = browse(
            listOf(book(22), book(10), book(5), book(1)),
            RemoteBrowseFilter.All, BookView.DURATION, null, "", Selection.ALL, Order.DEFAULT,
        ).groups
        assertEquals(listOf("1–5 hours", "5–10 hours", "10–20 hours", "20+ hours"), groups.map { it.name })
    }

    @Test
    fun rediscoverKeepsTheSameOrderForOneDayAndSkipsQueuedAndPlayedBooks() {
        val available = (1..10).map { book(it) }
        val catalog = available + book(11, played = true) + book(12).copy(queued = 0)
        val picks = shelfBooks(catalog, BookView.REDISCOVER, day = 123)
        assertEquals(available.toSet(), picks.toSet())
        assertEquals(picks, shelfBooks(catalog, BookView.REDISCOVER, day = 123))
    }
}
