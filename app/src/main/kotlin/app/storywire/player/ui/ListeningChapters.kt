package app.storywire.player.ui

import app.storywire.model.Book
import app.storywire.model.Chapter

// File-backed chapters need direct index seeks even when earlier durations are unknown.
internal fun Book.hasFileChapters(): Boolean {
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

internal val Book.hasChapterList: Boolean
    get() = (if (chapters.isEmpty()) parts.size else chapters.size) > 1

internal fun Book.listeningChapters(): List<Chapter> {
    if (!hasFileChapters()) return chapters
    var end = 0L
    return parts.mapIndexed { index, part ->
        val start = end
        end += part.durationMs.coerceAtLeast(0L)
        val title = part.title.trim().takeUnless {
            it.isEmpty() || it.equals("Part ${index + 1}", ignoreCase = true) ||
                (parts.size == 1 && it.equals(this.title, ignoreCase = true))
        } ?: "Chapter ${index + 1}"
        Chapter(part.id, title, start, end)
    }
}
