package app.storywire.model

import org.junit.Assert.assertFalse
import org.junit.Test

class OfflineDownloadTest {
    @Test
    fun downloadedRequiresEveryManifestPartToBeComplete() {
        val manifest = OfflineDownloadManifest(
            bookId = "book",
            generation = "generation-a",
            parts = listOf(
                OfflineDownloadPart(
                    bookId = "book",
                    generation = "generation-a",
                    sourcePartId = "part-1",
                    order = 0,
                    expectedBytes = 10L,
                    etag = null,
                    lastModified = null,
                    relativePath = "0.audio",
                    bytesDownloaded = 10L,
                    complete = true,
                    sha256 = "sha-1",
                ),
                OfflineDownloadPart(
                    bookId = "book",
                    generation = "generation-a",
                    sourcePartId = "part-2",
                    order = 1,
                    expectedBytes = 20L,
                    etag = null,
                    lastModified = null,
                    relativePath = "1.audio",
                    bytesDownloaded = 19L,
                    complete = false,
                    sha256 = null,
                ),
            ),
        )

        assertFalse(manifest.isComplete)
    }
}
