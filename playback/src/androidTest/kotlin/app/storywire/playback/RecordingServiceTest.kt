package app.storywire.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordingServiceTest {

    @Test
    fun automaticServerSeekCarriesTheExpectedBookAndOptionalProgressVersion() {
        for (version in listOf(null, 0L, 42L)) {
            val args = RecordingCommands.seek(
                operationId = "operation",
                partIndex = 1,
                partOffsetMs = 200L,
                cause = "server_sync",
                expectedBookId = "book",
                automatic = true,
                expectedUpdatedAtMs = version,
            )
            assertEquals("book", RecordingCommands.expectedCatalogBookId(args))
            assertTrue(RecordingCommands.automatic(args))
            assertEquals(version, RecordingCommands.expectedUpdatedAtMs(args))
        }
        assertFalse(RecordingCommands.automatic(RecordingCommands.seek("manual", 0, 0L, "scrub")))
    }

    @Test
    fun mediaSessionItemsExposeOnlyStableBookAndPartIdentity() {
        val book = localBook()

        val item = MediaItems.forBook(book).single()
        val extras = requireNotNull(item.mediaMetadata.extras)

        assertEquals(book.id, MediaItems.catalogBookId(item))
        assertEquals(book.parts.single().id, MediaItems.partId(item))
        assertEquals(2, extras.keySet().size)
        assertFalse(extras.toString().contains(book.parts.single().resource.toString()))
    }

    @Test
    fun appCommandsCarryOpaqueIdentityWithoutBookOrHistoryPayloads() {
        val args = RecordingCommands.loadBook(
            catalogBookId = "catalog-id",
            operationId = "operation-id",
            partIndex = 1,
            partOffsetMs = 2_000L,
            speed = 1.25f,
            startPlaying = false,
        )

        assertEquals("catalog-id", RecordingCommands.catalogBookId(args))
        assertEquals("operation-id", RecordingCommands.operationId(args))
        assertFalse(args.keySet().any { it.contains("token", ignoreCase = true) })
        assertFalse(args.keySet().any { it.contains("history", ignoreCase = true) })
        assertTrue(args.keySet().size <= 6)
    }

    @Test
    fun browseStreamingAndOfflineItemsUseTheSameContentArtwork() {
        val root = Uri.parse("content://app.storywire.player.carart/books")
        val ref = SourceBookRef(SourceAccount("connection", "user"), "library", "item")
        val part = SourcePartRef(ref, "part")
        val id = "source:book/one"
        val cover = root.buildUpon().appendPath(id).build()
        val book = localBook().copy(id = id, cover = cover)
        val entry = CarEntry("book/$id", book.title, playable = true)
        val session = ResolvedPlaybackSession(
            id = "session",
            book = ref,
            parts = listOf(ResolvedPlaybackPart(part, Uri.parse("https://server/audio"), "Part", 60_000L)),
            dataSourceFactory = DataSource.Factory { error("not opened") },
        )
        val items = listOf(
            entry.mediaItem(root),
            MediaItems.forBook(book).single(),
            MediaItems.forLocalBook(book, listOf(Uri.parse("file:///offline"))).single(),
            MediaItems.forResolvedSession(book, session).single(),
        )
        items.forEach { assertEquals(cover, it.mediaMetadata.artworkUri) }
        assertEquals(null, carRoot.mediaItem(root).mediaMetadata.artworkUri)
        val unsafe = book.copy(cover = Uri.parse("https://server/cover?token=private"))
        assertEquals(null, MediaItems.forResolvedSession(unsafe, session).single().mediaMetadata.artworkUri)
    }

    @Test
    fun resolvedRemoteItemsRejectQueryBearingUrisBeforeMediaItemCreation() {
        val sourceBook = SourceBookRef(SourceAccount("connection", "user"), "library", "item")
        val sourcePart = SourcePartRef(sourceBook, "audio")
        val book = localBook().copy(
            sourceRef = sourceBook,
            parts = listOf(
                localBook().parts.single().copy(resource = PlaybackResource.Source(sourcePart)),
            ),
        )
        val session = ResolvedPlaybackSession(
            id = "session",
            book = sourceBook,
            parts = listOf(
                ResolvedPlaybackPart(
                    ref = sourcePart,
                    uri = Uri.parse("https://server/audio?token=private-token"),
                    title = "Part",
                    durationMs = 60_000L,
                ),
            ),
            dataSourceFactory = DataSource.Factory { error("not opened") },
        )

        assertThrows(IllegalArgumentException::class.java) {
            MediaItems.forResolvedSession(book, session)
        }
    }

    private fun localBook(): Book = Book(
        id = "catalog-id",
        title = "Book",
        author = "Author",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 60_000L,
        parts = listOf(
            BookPart(
                id = "part-id",
                title = "Part",
                index = 0,
                durationMs = 60_000L,
                resource = PlaybackResource.Local(Uri.parse("content://library/private-audio")),
            ),
        ),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )
}
