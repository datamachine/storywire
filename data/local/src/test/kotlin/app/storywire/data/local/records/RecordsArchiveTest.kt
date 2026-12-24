package app.storywire.data.local.records

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RecordsArchiveTest {
    @Test
    fun stagingAssignsOpaqueIdsAndConsumesOnlyTheRequestedStage() = runBlocking {
        val store = InMemoryArchiveStagingStore(idGenerator = { "stage-1" })
        val document = ArchiveDocument(
            books = listOf(ArchiveBook("book-1", null, "Book", null, "layout-1")),
            layouts = listOf(ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", null)))),
        )

        val id = store.create(document)

        assertEquals("stage-1", id)
        assertEquals(document, store.read("stage-1"))
        assertEquals(null, store.read("/tmp/stage-1"))
    }

    @Test
    fun duplicateOpaqueStageIdsAreRejectedWithoutReplacingExistingData() = runBlocking {
        val store = InMemoryArchiveStagingStore(idGenerator = { "same" })
        val first = ArchiveDocument()
        val second = ArchiveDocument(version = ArchiveDocument.VERSION)

        store.create(first)
        assertThrows(IllegalStateException::class.java) { runBlocking { store.create(second) } }
        assertEquals(first, store.read("same"))
    }

    @Test
    fun stagingReportCountsValidatedPersonalBooks() {
        val document = ArchiveDocument(
            books = listOf(ArchiveBook("book-1", null, "Book", null, "layout-1")),
        )

        assertEquals(1L, ArchiveReport.forDocument(document).added)
    }

    @Test
    fun stagingRejectsWhenPrivateCapacityIsExhausted() = runBlocking {
        val store = InMemoryArchiveStagingStore(maxStages = 1, maxBytes = 64L)
        val document = ArchiveDocument(
            books = listOf(ArchiveBook("book-1", null, "A book", null, "layout-1")),
            layouts = listOf(ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", null)))),
        )

        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.create(document) } }

        val roomy = InMemoryArchiveStagingStore(maxStages = 1, maxBytes = 10_000L)
        roomy.create(ArchiveDocument())
        assertThrows(IllegalStateException::class.java) { runBlocking { roomy.create(ArchiveDocument()) } }
        Unit
    }

    @Test
    fun cumulativePrivateByteLimitRejectsSeveralIndividuallyAllowedStages() = runBlocking {
        val store = InMemoryArchiveStagingStore(maxStages = 4, maxBytes = 14_000L)

        store.create(ArchiveDocument())
        store.create(ArchiveDocument())
        store.create(ArchiveDocument())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.create(ArchiveDocument()) } }
        Unit
    }
}
