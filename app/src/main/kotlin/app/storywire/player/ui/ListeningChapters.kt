package app.storywire.player.ui

import app.storywire.model.Book
import app.storywire.model.Chapter
import app.storywire.playback.hasFileChapters
import app.storywire.playback.sectionLabel

internal val Book.hasChapterList: Boolean
    get() = (if (chapters.isEmpty()) parts.size else chapters.size) > 1

internal fun Book.listeningChapters(): List<Chapter> {
    if (!hasFileChapters()) return chapters.mapIndexed { index, chapter ->
        chapter.copy(title = sectionLabel(index, chapter.title, chapters.size))
    }
    var end = 0L
    return parts.mapIndexed { index, part ->
        val start = end
        end += part.durationMs.coerceAtLeast(0L)
        val name = part.title.takeUnless { it.equals(title, ignoreCase = true) }
        Chapter(part.id, sectionLabel(index, name, parts.size, file = true), start, end)
    }
}
