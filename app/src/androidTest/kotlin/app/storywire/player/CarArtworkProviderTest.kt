package app.storywire.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.OfflineDownloadState
import app.storywire.model.OfflineNetworkPolicy
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceIdentity
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePartRef
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class CarArtworkProviderTest {
    @Test
    fun indexedBookUsesPhoneCoverWithNoServerConnection() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StorywireApplication
        val library = app.container.libraryRepository
        val index = app.container.remoteLibraryIndex
        val account = SourceAccount(UUID.randomUUID().toString(), "user")
        val ref = SourceBookRef(account, "library", "item")
        val part = SourcePartRef(ref, "part")
        val id = SourceIdentity.bookId(ref)
        val directory = File(app.filesDir, "covers").apply { mkdirs() }
        val file = File.createTempFile("car-", ".png", directory)
        try {
            val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.GREEN)
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val cover = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            val book = Book(
                id = id, title = "Offline cover", author = "Test Author", seriesName = null, seriesPosition = null,
                description = null, cover = cover, totalDurationMs = 8_000L,
                parts = listOf(BookPart(SourceIdentity.partId(part), "Part", 0, 8_000L, PlaybackResource.Source(part))),
                chapters = listOf(Chapter("chapter", "Chapter Twelve", 0L, 8_000L)),
                progress = null, addedAtMs = 1L, lastPlayedAtMs = null, sourceRef = ref,
            )
            library.saveSourceBook(book)
            index.replaceLibraryMetadata(account, SourceLibrary(ref.libraryId, "Books"), "Test", enabled = true)
            index.replaceLibrary(account, ref.libraryId, listOf(SourceBookSummary(ref, book.title, null)), syncedAtMs = 1L)
            withTimeout(5_000) { app.carBooks.first { rows -> rows.any { it.summary?.ref == ref } } }
            val uri = Uri.parse("content://${app.packageName}.carart/books/now-playing").buildUpon().appendPath(id).build()
            val art = app.contentResolver.openInputStream(uri).use { requireNotNull(BitmapFactory.decodeStream(it)) }
            assertEquals(Color.GREEN, art.getPixel(art.width / 2, art.height / 2))
            checkOfflineSessionArtwork(app, book)
        } finally {
            index.deleteForAccount(account.connectionId)
            library.deleteBook(id)
            file.delete()
        }
    }

    private suspend fun checkOfflineSessionArtwork(app: StorywireApplication, book: Book) {
        val downloads = app.container.offlineDownloadRepository
        val player = app.container.playbackController
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val sessions = requireNotNull(app.getSystemService(MediaSessionManager::class.java))
        val size = 16_000 * 8
        val audio = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size).array()
        val digest = MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) }
        val generation = downloads.createManifest(book, networkPolicy = OfflineNetworkPolicy.ANY).generation
        try {
            val store = downloads.fileStore()
            store.writeAt(store.partialFile(book.id, generation, 0), 0L, audio)
            downloads.publishPart(book.id, book.parts.single().id, generation, digest)
            downloads.updateState(book.id, generation, OfflineDownloadState.DOWNLOADED)
            withContext(Dispatchers.Main) {
                player.connect()
                player.play(book).getOrThrow()
            }
            automation.adoptShellPermissionIdentity(android.Manifest.permission.MEDIA_CONTENT_CONTROL)
            try {
                withTimeout(10_000) {
                    while (true) {
                        val metadata = sessions.getActiveSessions(null)
                            .firstOrNull { it.packageName == app.packageName }?.metadata
                        val art = metadata?.description?.iconBitmap
                        if (metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM) == book.title && art != null) {
                            assertEquals(Color.GREEN, art.getPixel(art.width / 2, art.height / 2))
                            assertEquals(book.title, metadata.description.title.toString())
                            val subtitle = metadata.description.subtitle.toString()
                            assertEquals(subtitle, metadata.getString(MediaMetadata.METADATA_KEY_ARTIST))
                            assertEquals(book.author, metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))
                            org.junit.Assert.assertTrue(subtitle.matches(Regex("""Ch\. 12 · 0:0[0-7] · <1m left""")))
                            break
                        }
                        delay(100)
                    }
                }
            } finally {
                automation.dropShellPermissionIdentity()
            }
        } finally {
            withContext(Dispatchers.Main) { player.stopAndFlush() }
            downloads.remove(book.id)
        }
    }

    @Test
    fun completeJacketFitsInsideTheDashboardAboveItsControls() {
        val cover = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        cover.eraseColor(Color.RED)
        val art = playerArtwork(cover)
        // The 410 x 700 card center-crops the art and overlays its bottom quarter.
        val left = (art.width - art.height * 410 / 700) / 2
        assertEquals(Color.TRANSPARENT, art.getPixel(left, art.height / 2))
        assertEquals(Color.TRANSPARENT, art.getPixel(art.width - left - 1, art.height / 2))
        assertEquals(Color.TRANSPARENT, art.getPixel(art.width / 2, art.height * 3 / 4))
        assertEquals(Color.RED, art.getPixel(art.width / 2, art.height / 2))
    }
}
