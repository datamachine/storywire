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
        assertEquals("Play offline", downloadAction(OfflineDownloadState.DOWNLOADED))
    }

    @Test
    fun failedDownloadOffersRetry() {
        assertEquals("Retry", downloadAction(OfflineDownloadState.FAILED))
    }

    @Test
    fun activeDownloadOffersPause() {
        assertEquals("Pause", downloadAction(OfflineDownloadState.DOWNLOADING))
    }
}
