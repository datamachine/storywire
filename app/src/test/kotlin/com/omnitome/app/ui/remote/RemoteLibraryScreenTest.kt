package com.omnitome.app.ui.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLibraryScreenTest {
    @Test
    fun compactCatalogKeepsTwoCoverColumns() {
        assertEquals(2, remoteLibraryGridColumnCount(360f))
        assertEquals(2, remoteLibraryGridColumnCount(412f))
        assertTrue(remoteLibraryGridColumnCount(800f) >= 2)
    }
    @Test
    fun importActionNamesTheLibraryDestination() {
        assertEquals("Add to library", remoteLibraryImportActionLabel(isImporting = false))
        assertEquals("Adding…", remoteLibraryImportActionLabel(isImporting = true))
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
            "Could not reach Audiobookshelf.",
            remoteLibraryStatusMessage(RemoteLibraryUiState(syncErrorMessage = "Could not reach Audiobookshelf.")),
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
}
