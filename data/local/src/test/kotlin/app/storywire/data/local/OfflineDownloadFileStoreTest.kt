package app.storywire.data.local

import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OfflineDownloadFileStoreTest {
    private lateinit var root: java.io.File
    private lateinit var store: OfflineDownloadFileStore

    @Before
    fun setUp() {
        root = Files.createTempDirectory("storywire-offline").toFile()
        store = OfflineDownloadFileStore(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun publishesPartAtomicallyAndTracksGeneration() {
        val partial = store.partialFile("book", "generation-a", 0)
        store.writeAt(partial, 0L, "audio".encodeToByteArray())
        store.sync(partial)
        val published = store.publishPart("book", "generation-a", 0)

        assertTrue(published.isFile)
        assertEquals("audio", published.readText())
        assertFalse(partial.exists())
        assertEquals(listOf("generation-a"), store.publishedGenerations("book"))
    }

    @Test
    fun availableBytesReportsSpaceWhenRootDoesNotYetExist() {
        val missingRoot = java.io.File(root, "not-yet-created")
        val missingStore = OfflineDownloadFileStore(missingRoot)

        assertTrue(missingStore.availableBytes() > 0L)
    }
}
