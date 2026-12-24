package app.storywire.player.ui.player

import app.storywire.model.Chapter
import app.storywire.playback.PlaybackState

internal data class PlayerSeek(val positionMs: Long, val partIndex: Int? = null)

internal data class PlayerSection(
    val start: PlayerSeek,
    val elapsedMs: Long,
    val durationMs: Long,
    val previous: PlayerSeek?,
    val next: PlayerSeek?,
) {
    // Allow a second tap after playback has already resumed from the start.
    fun previousTarget(isPlaying: Boolean): PlayerSeek? = when {
        elapsedMs == 0L -> previous
        isPlaying && elapsedMs < 1_000L && previous != null -> previous
        else -> start
    }

    fun seek(offsetMs: Long) = start.copy(
        positionMs = start.positionMs + offsetMs.coerceIn(0L, durationMs.coerceAtLeast(0L)),
    )
}

internal fun partSection(state: PlaybackState, durationMs: Long, partCount: Int): PlayerSection {
    val index = state.currentPartIndex
    return PlayerSection(
        start = PlayerSeek(0L, index),
        elapsedMs = state.currentPartPositionMs,
        durationMs = if (partCount == 1 && durationMs <= 0) state.wholeBookDurationMs else durationMs,
        previous = if (index > 0) PlayerSeek(0L, index - 1) else null,
        next = if (index + 1 < partCount) PlayerSeek(0L, index + 1) else null,
    )
}

internal fun chapterLabel(index: Int?, title: String?): String = when {
    index == null -> "Introduction"
    title.isNullOrBlank() -> "Chapter ${index + 1}"
    else -> title.trim()
}

internal fun chapterSection(state: PlaybackState, chapters: List<Chapter>): PlayerSection {
    // Audio before the first marker has its own range.
    val index = state.currentChapterIndex ?: -1
    val chapter = chapters.getOrNull(index)
    val start = chapter?.startMs ?: 0L
    val next = chapters.getOrNull(index + 1)?.startMs
    val end = next ?: chapter?.endMs?.takeIf { it > start } ?: state.wholeBookDurationMs
    return PlayerSection(
        start = PlayerSeek(start),
        elapsedMs = (state.wholeBookPositionMs - start).coerceAtLeast(0L),
        durationMs = end - start,
        previous = chapters.getOrNull(index - 1)?.let { PlayerSeek(it.startMs) },
        next = next?.let { PlayerSeek(it) },
    )
}
