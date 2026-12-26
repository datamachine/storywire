package app.storywire.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedChaptersTest {
    @Test
    fun markersAreOrderedDeduplicatedAndBoundedByTheNextChapter() {
        val chapters = embeddedChapters(
            "book", 10000L,
            listOf(
                ChapterMarker(" ", 3000L, -1L),
                ChapterMarker(" Opening ", 0L, 9000L),
                ChapterMarker("Duplicate", 0L, 9000L),
                ChapterMarker("Invalid", -1L, 0L),
                ChapterMarker("Past end", 10000L, 12000L),
            ),
        )
        assertEquals(listOf("Opening", "Track 2 of 2"), chapters.map { it.title })
        assertEquals(listOf(0L, 3000L), chapters.map { it.startMs })
        assertEquals(listOf(3000L, 10000L), chapters.map { it.endMs })
        assertEquals(listOf("book:chapter:0", "book:chapter:1"), chapters.map { it.id })
    }

    @Test
    fun missingMetadataLeavesPartsAvailable() {
        assertTrue(embeddedChapters("book", 10000L, emptyList()).isEmpty())
    }
}
