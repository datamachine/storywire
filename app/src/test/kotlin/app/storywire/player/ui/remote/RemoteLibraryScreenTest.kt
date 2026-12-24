package app.storywire.player.ui.remote

import app.storywire.data.local.DeviceTitle
import app.storywire.player.catalog.BookView
import app.storywire.player.catalog.LibraryTitle
import app.storywire.player.catalog.ListeningBook
import app.storywire.player.catalog.Order
import app.storywire.player.catalog.Selection
import app.storywire.player.catalog.browse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount

class RemoteLibraryScreenTest {
    @Test
    fun seriesGroupIncludesEveryInstallmentInOrderAndExcludesSimilarNames() {
        fun book(id: String, series: String, number: Double) = ListeningBook(
            LibraryTitle.Device(DeviceTitle(id, id, "Writer", series, number, null)),
        )
        val books = listOf(book("second", "A/B", 2.0), book("other", "A/B Stories", 1.0), book("first", "A/B", 1.0))
        val result = browse(books, RemoteBrowseFilter.All, BookView.SERIES, "A/B", "", Selection.ALL, Order.DEFAULT)
        assertEquals(listOf("first", "second"), result.titles.map { it.item.id })
    }

    @Test
    fun compactCatalogKeepsTwoCoverColumns() {
        assertEquals(2, remoteLibraryGridColumnCount(360f))
        assertEquals(2, remoteLibraryGridColumnCount(412f))
        assertTrue(remoteLibraryGridColumnCount(800f) >= 2)
    }
    @Test
    fun deviceBooksHaveTrimmedAuthorsAndRemainAccessibleWithoutGenreTags() {
        val book = app.storywire.data.local.DeviceTitle("file", "B", " Writer ", null, null, null)
        val titles = listOf(ListeningBook(LibraryTitle.Device(book)))
        val results = browse(titles, RemoteBrowseFilter.All, BookView.AUTHORS, null, "", Selection.ALL, Order.DEFAULT)
        assertEquals("Writer", results.groups.single().name)
        val genre = browse(titles, RemoteBrowseFilter.All, BookView.GENRE, "Uncategorized", "writer", Selection.ALL, Order.DEFAULT)
        assertEquals("file", genre.titles.single().item.id)
    }

    @Test
    fun statusReportsSyncAndStaleAndFreshStates() {
        assertEquals(
            "Updating library index…",
            remoteLibraryStatusMessage(RemoteLibraryUiState(isSyncing = true)),
        )
        assertEquals(
            "Offline — showing the saved library",
            remoteLibraryStatusMessage(RemoteLibraryUiState(lastSyncedAtMs = 1L, isStale = true)),
        )
        assertEquals(
            "Library index up to date",
            remoteLibraryStatusMessage(RemoteLibraryUiState(lastSyncedAtMs = 1L, isStale = false)),
        )
        assertNull(remoteLibraryStatusMessage(RemoteLibraryUiState()))
    }

    @Test
    fun syncErrorTakesPrecedenceInStatus() {
        assertEquals(
            "Could not reach the remote server.",
            remoteLibraryStatusMessage(RemoteLibraryUiState(syncErrorMessage = "Could not reach the remote server.")),
        )
    }

    @Test
    fun emptyMessageCoversNeverSyncedEmptyAndNoMatches() {
        assertEquals(
            "Building library index…",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(isSyncing = true, neverSynced = true), hasQuery = false),
        )
        assertEquals(
            "No books in this library.",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(neverSynced = false), hasQuery = false),
        )
        assertEquals(
            "No books match “dune”. Clear search to see all books.",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(), hasQuery = true, query = "dune"),
        )
        assertNull(remoteLibraryEmptyMessage(RemoteLibraryUiState(isLoading = true), hasQuery = false))
    }

    @Test
    fun combinedFilterLabelsIncludeAllServerAndLibraryIdentity() {
        val key = RemoteLibraryKey(SourceAccount("server-1", "reader"), "music")
        assertEquals("All libraries", remoteLibraryFilterLabel(RemoteBrowseFilter.All))
        assertEquals("Server One", remoteLibraryFilterLabel(RemoteBrowseFilter.Connection("server-1"), mapOf("server-1" to "Server One")))
        assertEquals("Server One · Music", remoteLibraryFilterLabel(RemoteBrowseFilter.Library(key), mapOf("server-1" to "Server One"), mapOf(key to "Music")))
    }

    @Test
    fun originLabelKeepsServerAndLibraryVisibleForEveryCard() {
        assertEquals("Server One · Music", remoteLibraryOriginLabel("Server One", "Music"))
    }

    @Test
    fun statusShowsPartialLibraryErrorsWithoutHidingCachedRows() {
        val key = RemoteLibraryKey(SourceAccount("server-1", "reader"), "music")
        assertEquals(
            "Music: Remote request failed. Try again.",
            remoteLibraryStatusMessage(
                RemoteLibraryUiState(
                    indexedBooks = listOf(),
                    syncStatuses = mapOf(key to RemoteLibrarySyncStatus.Failed(IllegalStateException("offline"))),
                    libraries = listOf(RemoteLibraryUiLibrary(key, "Music", "Server One", enabled = true)),
                ),
            ),
        )
    }

    @Test
    fun emptyMessageDistinguishesEmptyLibraryFromNoMatches() {
        assertEquals(
            "No books match “dune”. Clear search to see all books.",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(), hasQuery = true, query = "dune"),
        )
        assertEquals(
            "No books in this library.",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(), hasQuery = false),
        )
    }
}
