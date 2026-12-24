package app.storywire.player

import app.storywire.data.local.damagedPartNumbers
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.OfflineDownloadState
import app.storywire.model.OfflineNetworkPolicy
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourcePartRef
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadVerificationTest {
    @Test
    fun incompleteCorruptedAndDifferentServerAudioCannotReplaceTheStream() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val container = app.container
        container.remoteConnectionRegistry.awaitRestored()
        val repo = container.offlineDownloadRepository
        val resolver = container.offlinePlaybackResolver
        val ref = SourceBookRef(SourceAccount(UUID.randomUUID().toString(), "u"), "library", "item")
        val part = SourcePartRef(ref, "part")
        val book = Book(
            id = SourceIdentity.bookId(ref), title = "Download fixture", author = null,
            seriesName = null, seriesPosition = null, description = null, cover = null,
            totalDurationMs = 120_000L,
            parts = listOf(BookPart(SourceIdentity.partId(part), "Part", 0, 120_000L, PlaybackResource.Source(part))),
            chapters = emptyList(), progress = null, addedAtMs = 1L, lastPlayedAtMs = null, sourceRef = ref,
        )
        try {
            container.libraryRepository.saveSourceBook(book)
            val generation = repo.createManifest(book, networkPolicy = OfflineNetworkPolicy.ANY).generation
            val store = repo.fileStore()
            val bytes = "audio fixture".toByteArray()
            store.writeAt(store.partialFile(book.id, generation, 0), 0L, bytes)
            assertNull(resolver.localParts(book))
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            repo.publishPart(book.id, book.parts.single().id, generation, digest)
            repo.updateState(book.id, generation, OfflineDownloadState.DOWNLOADED)
            assertNotNull(resolver.localParts(book))
            val other = ref.copy(account = ref.account.copy(connectionId = "different-server"))
            assertNull(resolver.localParts(book.copy(id = SourceIdentity.bookId(other), sourceRef = other)))
            store.publishedFile(book.id, generation, 0).writeBytes("broken".toByteArray())
            assertEquals(listOf(1), repo.damagedPartNumbers(book, generation))
            assertFalse(container.downloadCoordinator.verify(book))
            assertEquals("MISSING_FILE", repo.find(book.id)?.errorCategory)
            assertNull(resolver.localParts(book))
        } finally {
            repo.remove(book.id)
            container.libraryRepository.deleteBook(book.id)
        }
    }
}
