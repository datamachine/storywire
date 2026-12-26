package app.storywire.player.ui.player

import app.storywire.playback.sectionLabel
import app.storywire.playback.PlayerSeek
import app.storywire.playback.chapterSection
import app.storywire.playback.partSection
import app.storywire.model.Chapter
import app.storywire.playback.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSectionTest {
    private val chapters = listOf(
        Chapter("a", "One", 0L, 8_000L),
        Chapter("b", "Two", 8_000L, 16_000L),
        Chapter("c", "Three", 16_000L, -1L),
    )
    private val state = PlaybackState.Idle.copy(
        wholeBookPositionMs = 12_000L,
        wholeBookDurationMs = 25_000L,
        currentChapterIndex = 1,
    )

    @Test
    fun embeddedTitleTakesPrecedenceOverMarkerNumber() {
        assertEquals("Chapter Five", sectionLabel(7, "Chapter Five", 10))
        assertEquals("Chapter 1", sectionLabel(3, "Chapter 1", 10, file = true))
        assertEquals("Chapter 1", sectionLabel(3, "Chapter 1.mp3", 10, file = true))
        assertEquals("Prologue", sectionLabel(0, "Prologue", 10))
        assertEquals("Track 8 of 10", sectionLabel(7, " ", 10))
    }

    @Test
    fun previousRestartsThenGoesBackAtTheStartOrDuringAQuickSecondTap() {
        val section = chapterSection(state, chapters)
        assertEquals(section.start, section.previousTarget(isPlaying = false))
        assertEquals(PlayerSeek(0L), section.copy(elapsedMs = 0L).previousTarget(isPlaying = false))
        val resumed = section.copy(elapsedMs = 500L)
        assertEquals(PlayerSeek(0L), resumed.previousTarget(isPlaying = true))
        assertEquals(section.start, resumed.previousTarget(isPlaying = false))
        assertEquals(section.start, section.copy(elapsedMs = 1_000L).previousTarget(isPlaying = true))
    }

    @Test
    fun firstChapterCanRestartButCannotGoFurtherBack() {
        val first = chapterSection(state.copy(currentChapterIndex = 0, wholeBookPositionMs = 3_000L), chapters)
        assertEquals(PlayerSeek(0L), first.previousTarget(isPlaying = true))
        assertNull(first.copy(elapsedMs = 0L).previousTarget(isPlaying = false))
    }

    @Test
    fun chapterScrubUsesLocalTimeAndNextJumpsToAdjacentStart() {
        val section = chapterSection(state, chapters)
        assertEquals(4_000L, section.elapsedMs)
        assertEquals(8_000L, section.durationMs)
        assertEquals(PlayerSeek(10_000L), section.seek(2_000L))
        assertEquals(PlayerSeek(8_000L), section.previousTarget(isPlaying = true))
        assertEquals(PlayerSeek(16_000L), section.next)
    }

    @Test
    fun outerButtonsStopAtBookBoundariesAndLastChapterUsesKnownBookEnd() {
        assertNull(chapterSection(state.copy(currentChapterIndex = 0), chapters).previous)
        val last = chapterSection(state.copy(currentChapterIndex = 2, wholeBookPositionMs = 16_000L), chapters)
        assertNull(last.next)
        assertEquals(0L, last.elapsedMs)
        assertEquals(9_000L, last.durationMs)
    }

    @Test
    fun partSeeksKeepFileCoordinatesEvenWithUnknownBookDuration() {
        val part = PlaybackState.Idle.copy(currentPartIndex = 1, currentPartPositionMs = 700L, wholeBookDurationMs = -1L)
        val section = partSection(part, durationMs = 5_000L, partCount = 3)
        assertEquals(700L, section.elapsedMs)
        assertEquals(PlayerSeek(800L, 1), section.seek(800L))
        assertEquals(PlayerSeek(0L, 1), section.previousTarget(isPlaying = false))
        assertEquals(PlayerSeek(0L, 0), section.copy(elapsedMs = 0L).previousTarget(isPlaying = false))
        assertEquals(PlayerSeek(0L, 2), section.next)
    }
}
