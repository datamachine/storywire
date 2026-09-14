package com.omnitome.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omnitome.model.Book
import com.omnitome.model.BookPart
import com.omnitome.model.PlaybackResource
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourcePartRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordingServiceTest {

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
    fun resolvedRemoteItemsKeepCredentialsOutOfMetadataExtras() {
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

        val item = MediaItems.forResolvedSession(book, session).single()
        val extras = requireNotNull(item.mediaMetadata.extras)

        assertEquals(setOf("catalog-id", "part-id"), extras.keySet().mapTo(mutableSetOf()) { extras.getString(it) })
        assertFalse(extras.toString().contains("private-token"))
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
