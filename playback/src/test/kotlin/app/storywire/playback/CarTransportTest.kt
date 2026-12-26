package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.records.Bookmark
import app.storywire.model.records.SavedPosition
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
    fun browserUsesAuthoredMarkersAndIncludesAudioBeforeFirstMarker() {
        val marked = book.copy(chapters = listOf(
            Chapter("p", "Prologue", 5_000L, 30_000L),
            Chapter("c", "Chapter 1", 30_000L, 60_000L),
        ))
        val rows = marked.carChapters()
        assertEquals(listOf("Introduction", "Prologue", "Chapter 1"), rows.map { it.entry.title })
        assertEquals(listOf(0L, 5_000L, 30_000L), rows.map { it.target.positionMs })
        assertEquals(PlayerSeek(30_000L), rows.last().target)
        assertEquals(emptyList<CarJump>(), book.carChapters())
    }

    @Test
    fun bookmarksRequireTheActiveRecordAndMatchingLayoutAndKeepFileCoordinates() {
        val files = book.copy(parts = listOf(file.copy(durationMs = -1L), file.copy(id = "two", index = 1)))
        val saved = SavedPosition("record", "two", 4_000L, null, files.mediaLayout().revision)
        val mark = Bookmark("id", saved, "A clue", "Private note", 123L, 123L)
        val marks = listOf(
            mark,
            mark.copy(position = saved.copy(layoutRevision = "old")),
            mark.copy(position = saved.copy(offsetMs = 80_000L)),
            mark.copy(position = saved.copy(recordBookId = "other")),
        )
        val jump = files.carBookmarks("record", marks).single()
        assertEquals("A clue", jump.entry.title)
        assertEquals(PlayerSeek(4_000L, 1), jump.target)
        assertEquals(PlayerSeek(0L, 1), files.carChapters().last().target)
    }

    @Test
    fun longTitlesKeepCountdownVisibleAndFinishEstimateUsesListeningSpeed() {
        val name = "Chapter 1 — A very long chapter title"
        val marked = book.copy(chapters = listOf(Chapter("one", name, 0L, 60_000L)))
        val display = marked.carDisplay(0, 10_000L, 2f, finish = {
            assertEquals(25_000L, it)
            "9:30"
        })
        assertEquals("2× · <1m left · $name · Ends 9:30", display?.subtitle)
        assertEquals("Bookmark saved · 1 min left", book.carDisplay(0, 0L, 1f, notice = "Bookmark saved")?.subtitle)
    }

    @Test
    fun fourthMarkerKeepsAuthoredNumberAndBothTimesFollowSpeed() {
        val marked = book.copy(
            totalDurationMs = 900_000L,
            parts = listOf(file.copy(durationMs = 900_000L)),
            chapters = listOf("Prologue", "Author’s Note", "Intro", "Chapter 1", "Chapter 2").mapIndexed { i, name ->
                Chapter("$i", name, i * 180_000L, (i + 1) * 180_000L)
            },
        )
        assertEquals(
            "1.5× · Chapter 1 · 2m left · Book 4m",
            marked.carDisplay(0, 540_000L, 1.5f)?.subtitle,
        )
        assertEquals("Intro · <1m left · Book 6m", marked.carDisplay(0, 539_999L, 1f)?.subtitle)
    }

    @Test
    fun unnamedFilesUseTrackNumbersAndDoNotGuessUnknownTime() {
        val files = book.copy(
            totalDurationMs = -1L,
            parts = listOf(file, file.copy(id = "b", title = "02.mp3", index = 1, durationMs = -1L)),
        )
        assertEquals("Track 2 of 2", files.carDisplay(1, 100L, 1f)?.subtitle)
        assertEquals("1 min left", book.carDisplay(0, 0L, 1f)?.subtitle)
    }

    @Test
    fun speedCyclesFromCustomValuesAndWraps() {
        assertEquals(1.25f, nextCarSpeed(1.1f))
        assertEquals(1.5f, nextCarSpeed(1.25f))
        assertEquals(1f, nextCarSpeed(2f))
    }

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
