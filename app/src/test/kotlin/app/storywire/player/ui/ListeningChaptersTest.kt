package app.storywire.player.ui

import app.storywire.model.Book
import app.storywire.playback.hasFileChapters
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningChaptersTest {
    private val source = SourceBookRef(SourceAccount("test", "user"), "library", "book")
    private val audio = PlaybackResource.Source(SourcePartRef(source, "audio"))
    private val file = BookPart("a", "Story", 0, 60_000L, audio)
    private val book = Book(
        id = "book",
        title = "Story",
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 60_000L,
        parts = listOf(file),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )

    @Test
    fun listAppearsOnlyWhenMultipleMarkersAreDiscovered() {
        assertFalse(book.hasChapterList)
        assertEquals("Track 1 of 1", book.listeningChapters().single().title)
        val first = Chapter("one", "Opening", 0, 20_000)
        assertFalse(book.copy(chapters = listOf(first)).hasChapterList)
        val markers = listOf(first, Chapter("two", "Ending", 20_000, 60_000))
        val updated = book.copy(chapters = markers)
        assertTrue(updated.hasChapterList)
        assertFalse(updated.hasFileChapters())
        assertEquals(markers, updated.listeningChapters())
    }

    @Test
    fun unknownFileLengthsKeepEachChapterIndividuallySelectable() {
        val files = listOf(file.copy(durationMs = -1), file.copy(id = "b", index = 1, title = "Part 2"))
        val multi = book.copy(parts = files)
        assertTrue(multi.hasChapterList)
        assertTrue(multi.hasFileChapters())
        assertEquals(listOf("a", "b"), multi.listeningChapters().map { it.id })
        assertEquals("Track 2 of 2", multi.listeningChapters().last().title)
    }
}
