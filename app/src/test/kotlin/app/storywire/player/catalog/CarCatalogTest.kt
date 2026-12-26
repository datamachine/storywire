package app.storywire.player.catalog

import app.storywire.data.local.DeviceTitle
import app.storywire.data.local.IndexedSourceBook
import app.storywire.data.local.db.ListeningState
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class CarCatalogTest {
    @Test
    fun upNextFollowsQueueOrderAndSkipsFinishedAndHiddenBooks() {
        fun row(id: String, index: Int) = ListeningBook(
            LibraryTitle.Device(DeviceTitle(id, id, null, null, null, null)),
            state = ListeningState(id, 0L, 10L, isComplete = id == "done", started = true, downloaded = false),
            queued = index,
            profile = BookProfile(hidden = id == "hidden"),
        )
        val rows = listOf(row("last", 4), row("current", 1), row("done", 2), row("hidden", 3), row("first", 0))
        assertEquals(listOf("last"), carQueue(rows, "current").map { it.title })
        assertEquals(listOf("first", "current", "last"), carQueue(rows, "outside").map { it.title })
        assertEquals(emptyList<String>(), carQueue(rows, "last").map { it.title })
    }

    @Test
    fun searchMatchesSeriesAndAuthorAndKeepsDistinctPlayableIds() {
        fun book(id: String) = ListeningBook(
            LibraryTitle.Device(DeviceTitle(id, "North", "Jane Writer", "Coast", null, null)),
        )
        val books = listOf(book("a/item"), book("b/item"), book("hidden").copy(profile = BookProfile(hidden = true)))
        val matches = carSearch(books, "coast writer")
        assertEquals(listOf("book/a/item", "book/b/item"), matches.filter { it.playable }.map { it.id })
        assertEquals(matches, carSearch(books, "NORTH"))
        assertEquals(0, carSearch(books, " ").size)
    }

    @Test
    fun recentlyAddedInterleavesLocalImportsWithServerAdditionsNewestFirst() {
        fun local(id: String, addedAtMs: Long) = ListeningBook(
            item = LibraryTitle.Device(DeviceTitle(id, id, null, null, null, null)),
            state = ListeningState(
                id, null, 10L, isComplete = false, started = false, downloaded = false, addedAtMs = addedAtMs,
            ),
        )
        val summary = SourceBookSummary(
            SourceBookRef(SourceAccount("server", "user"), "library", "item"),
            "Remote",
            author = null,
            sourceAddedAtSeconds = 2L,
        )
        val remote = ListeningBook(LibraryTitle.Remote(IndexedSourceBook(summary, "Server", "Library")))
        val books = listOf(
            local("Older", 1_999L), remote, local("Newer", 2_001L), local("Undated", 0L),
            local("Hidden", 3_000L).copy(profile = BookProfile(hidden = true)),
        )

        assertEquals(listOf("Newer", "Remote", "Older"), carCatalog(books).getValue("recent").map { it.title })
    }

    @Test
    fun equalTitlesRemainDistinctAndQueueAndSeriesUseTheirOwnOrder() {
        fun row(id: String, order: Double, queued: Int, offline: Boolean) = ListeningBook(
            item = LibraryTitle.Device(DeviceTitle(id, "Title", "Author", "Series", order, null)),
            state = ListeningState(id, 1L, 10L, isComplete = false, started = true, downloaded = offline),
            queued = queued,
            favorite = offline,
        )
        val catalog = carCatalog(listOf(row("a/item", 2.0, 0, true), row("b/item", 1.0, 1, false)))
        fun ids(folder: String) = catalog.getValue(folder).map { it.id }
        assertEquals(listOf("book/a/item", "book/b/item"), ids("queue"))
        assertEquals(listOf("book/b/item", "book/a/item"), ids("series/Series"))
        assertEquals(listOf("book/a/item"), ids("offline"))
        assertEquals(ids("offline"), ids("favorites"))
        assertEquals(2, ids("continue").size)
    }
}
