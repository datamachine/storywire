package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.Chapter

data class PlayerSeek(val positionMs: Long, val partIndex: Int? = null)

data class PlayerSection(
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

fun partSection(state: PlaybackState, durationMs: Long, partCount: Int): PlayerSection {
    val index = state.currentPartIndex
    return PlayerSection(
        start = PlayerSeek(0L, index),
        elapsedMs = state.currentPartPositionMs,
        durationMs = if (partCount == 1 && durationMs <= 0) state.wholeBookDurationMs else durationMs,
        previous = if (index > 0) PlayerSeek(0L, index - 1) else null,
        next = if (index + 1 < partCount) PlayerSeek(0L, index + 1) else null,
    )
}

fun chapterSection(state: PlaybackState, chapters: List<Chapter>): PlayerSection {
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

// File-backed chapters need direct index seeks even when earlier durations are unknown.
fun Book.hasFileChapters(): Boolean {
    if (chapters.isEmpty()) return true
    if (parts.size < 2 || chapters.size != parts.size) return false
    var start = 0L
    return parts.indices.all { index ->
        val part = parts[index]
        val chapter = chapters[index]
        val matches = chapter.startMs == start && chapter.title == part.title
        start += part.durationMs.coerceAtLeast(0L)
        matches
    }
}

fun Book.hasChapterNavigation(): Boolean =
    (if (chapters.isEmpty()) parts.size else chapters.size) > 1 || (chapters.firstOrNull()?.startMs ?: 0L) > 0L

private val audioFilename = Regex("(?i).+\\.(aac|flac|m4a|m4b|mp3|ogg|opus|wav)")
private val trackNumber = Regex("(?i)(?:track\\s*)?0*\\d+")

/** A position in the file list is not a chapter number supplied by the author. */
fun sectionLabel(index: Int?, title: String?, count: Int, file: Boolean = false): String {
    if (index == null) return "Introduction"
    val raw = title.orEmpty().trim()
    val name = if (file && audioFilename.matches(raw)) raw.substringBeforeLast('.').trim() else raw
    val placeholder = file && (name.equals("Part ${index + 1}", true) ||
        trackNumber.matches(name))
    if (name.isNotEmpty() && name != "Chapter" && !placeholder) return name
    return "Track ${index + 1} of $count"
}

fun Book.sectionTitle(partIndex: Int, chapterIndex: Int?): String = if (hasFileChapters()) {
    val name = parts.getOrNull(partIndex)?.title?.takeUnless { it.equals(title, ignoreCase = true) }
    sectionLabel(partIndex, name, parts.size, file = true)
} else {
    sectionLabel(chapterIndex, chapterIndex?.let { chapters.getOrNull(it)?.title }, chapters.size)
}
