package app.storywire.player.ui.downloads

import app.storywire.model.OfflineDownloadState
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadsUiLogicTest {
    @Test
    fun partialTransfersOfferDeletionAlongsidePauseResumeRetryOrSignIn() {
        assertEquals(
            setOf(
                OfflineDownloadState.DOWNLOADING,
                OfflineDownloadState.PAUSED,
                OfflineDownloadState.FAILED,
                OfflineDownloadState.NEEDS_SIGN_IN,
            ),
            OfflineDownloadState.entries.filter(::showDeletePartialDownload).toSet(),
        )
        assertEquals("Cancel download", downloadAction(OfflineDownloadState.QUEUED))
        assertEquals("Cancel download", downloadAction(OfflineDownloadState.WAITING_FOR_WIFI))
    }

    @Test
    fun missingDownloadOffersDownloadAction() {
        assertEquals("Download", downloadAction(null))
    }

    @Test
    fun downloadedBookUsesPlayOfflineAction() {
        assertEquals("Available offline", downloadAction(OfflineDownloadState.DOWNLOADED))
    }

    @Test
    fun failedDownloadOffersRetry() {
        assertEquals("Retry download", downloadAction(OfflineDownloadState.FAILED))
    }

    @Test
    fun activeDownloadOffersPause() {
        assertEquals("Pause download", downloadAction(OfflineDownloadState.DOWNLOADING))
    }

    @Test
    fun pausedDownloadUsesDownloadScopedResumeLabel() {
        assertEquals("Resume download", downloadAction(OfflineDownloadState.PAUSED))
    }

    @Test
    fun signInStateExplainsRequiredRecovery() {
        assertEquals("Sign in to continue download", downloadAction(OfflineDownloadState.NEEDS_SIGN_IN))
        assertEquals("Download paused", downloadStatus(OfflineDownloadState.NEEDS_SIGN_IN, "Reconnect Remote source to continue."))
    }

    @Test
    fun offlineCopyShowsOneStatusWithSizeWhenKnown() {
        assertEquals("Available offline · 512 B", offlineCopyLabel(512L))
        assertEquals("Available offline", offlineCopyLabel(0L))
    }

    @Test
    fun downloadedStatusExplainsOfflineAvailability() {
        assertEquals("Available offline", downloadStatus(OfflineDownloadState.DOWNLOADED, null))
    }

    @Test
    fun storageSummaryDistinguishesPartialTransfers() {
        assertEquals("976.6 KB stored · 1 partial download · 500.0 KB available", downloadStorageSummary(1_000_000L, 1, 512_000L))
        assertEquals("0 B stored · 0 partial downloads · 0 B available", downloadStorageSummary(0L, 0, 0L))
    }
}
