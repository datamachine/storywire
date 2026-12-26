package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarTransportTest {
    private val source = SourceBookRef(SourceAccount("test", "user"), "library", "item")
    private val file = BookPart("one", "Part 1", 0, 60_000L, PlaybackResource.Source(SourcePartRef(source, "one")))
    private val book = Book(
        id = "book",
        title = "Book",
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 60_000L,
        parts = listOf(file),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
    )

    @Test
    fun embeddedMarkersSupportRestartQuickPreviousAndNextWithoutWrapping() {
        val marked = book.copy(chapters = listOf(
            Chapter("a", "A", 0L, 12_000L),
            Chapter("b", "B", 12_000L, 60_000L),
        ))
        assertEquals(PlayerSeek(12_000L), marked.carChapterTarget(0, 500L, playing = true, forward = true))
        assertEquals(PlayerSeek(12_000L), marked.carChapterTarget(0, 12_500L, playing = false, forward = false))
        assertEquals(PlayerSeek(0L), marked.carChapterTarget(0, 12_500L, playing = true, forward = false))
        assertNull(marked.carChapterTarget(0, 12_500L, playing = true, forward = true))
        assertNull(marked.carChapterTarget(0, 0L, playing = false, forward = false))
    }

    @Test
    fun filesWithoutMarkersUseDirectPartSeeksEvenWhenDurationsAreUnknown() {
        val files = book.copy(parts = listOf(file.copy(durationMs = -1L), file.copy(id = "two", index = 1)))
        assertEquals(PlayerSeek(0L, 1), files.carChapterTarget(0, 500L, playing = true, forward = true))
        assertEquals(PlayerSeek(0L, 0), files.carChapterTarget(1, 0L, playing = false, forward = false))
        assertNull(book.carChapterTarget(0, 500L, playing = true, forward = false))
    }

    @Test
    fun remainingTimeUsesTheWholeBookAndClampsAtBothEnds() {
        assertEquals("22h 40m left", carTimeLeft(81_907_000L, 294_962L))
        assertEquals("1h 0m left", carTimeLeft(3_600_000L, -1L))
        assertEquals("2 min left", carTimeLeft(286_000L, 156_000L))
        assertEquals("<1 min left", carTimeLeft(60_000L, 1L))
        assertEquals("0 min left", carTimeLeft(60_000L, 62_000L))
    }

    @Test
    fun unknownDurationOmitsTheCountdown() {
        assertNull(carTimeLeft(0L, 100L))
        assertNull(carTimeLeft(-1L, 100L))
    }
}
