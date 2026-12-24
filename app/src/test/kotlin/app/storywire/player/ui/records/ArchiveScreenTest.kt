package app.storywire.player.ui.records

import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveScreenTest {
    @Test
    fun globalExportExplainsLibraryAndSavedRecordScope() {
        assertEquals(
            "Export includes bookmarks and listening history for books in your library and books in Saved records.",
            archiveScopeCopy(null),
        )
    }

    @Test
    fun perBookExportExplainsItsNarrowerScope() {
        assertEquals(
            "Export includes bookmarks and listening history for this book.",
            archiveScopeCopy("record-1"),
        )
    }
}
