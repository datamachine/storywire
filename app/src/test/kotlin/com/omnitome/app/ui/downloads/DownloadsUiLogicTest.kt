package com.omnitome.app.ui.downloads

import com.omnitome.model.OfflineDownloadState
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadsUiLogicTest {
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
    }

    @Test
    fun downloadedStatusExplainsOfflineAvailability() {
        assertEquals("Available offline", downloadStatus(OfflineDownloadState.DOWNLOADED, null))
    }
}
