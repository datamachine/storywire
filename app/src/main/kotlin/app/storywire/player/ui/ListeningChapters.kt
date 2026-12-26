package app.storywire.player.ui

import app.storywire.model.Book
import app.storywire.model.Chapter
import app.storywire.playback.hasFileChapters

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
