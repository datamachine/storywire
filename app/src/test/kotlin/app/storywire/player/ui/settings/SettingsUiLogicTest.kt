package app.storywire.player.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsUiLogicTest {
    @Test
    fun exportDescriptionExplainsScope() {
        assertEquals(
            "Includes books in your library and removed books; audio files are not included.",
            exportRecordsDescription(),
        )
    }

    @Test
    fun contextRewindCopyExplainsThePlaybackAdjustment() {
        assertEquals("Context rewind", contextRewindLabel())
        assertEquals(
            "Replay a little audio when you return after a break",
            contextRewindDescription(),
        )
    }

    @Test
    fun storageSummaryPluralizesPartialDownloadsAndFormatsBytes() {
        assertEquals(
            "0 B stored · 1 partial download · 2 books available offline",
            storageSummaryText(OfflineStorageSummary(offlineBytes = 0L, partialDownloads = 1, offlineBooks = 2)),
        )
        assertEquals(
            "2.0 KB stored · 2 partial downloads · 0 books available offline",
            storageSummaryText(OfflineStorageSummary(offlineBytes = 2048L, partialDownloads = 2, offlineBooks = 0)),
        )
    }
}
