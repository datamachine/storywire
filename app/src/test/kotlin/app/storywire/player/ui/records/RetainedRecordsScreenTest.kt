package app.storywire.player.ui.records

import org.junit.Assert.assertEquals
import org.junit.Test

class RetainedRecordsScreenTest {
    @Test
    fun retainedManagementHasAnAllRecordsArchiveEntryPoint() {
        assertEquals("Export bookmarks & history", retainedArchiveActionLabel(hasRecords = true))
        assertEquals("Export bookmarks & history", retainedArchiveActionLabel(hasRecords = false))
        assertEquals("Saved records", savedRecordsTitle())
        assertEquals("No saved records from removed books.", savedRecordsEmptyCopy())
        assertEquals(
            "Bookmarks and listening history from books removed from your library appear here. Playback and restore stay disabled until a book is relinked.",
            savedRecordsScopeCopy(),
        )
    }
}
