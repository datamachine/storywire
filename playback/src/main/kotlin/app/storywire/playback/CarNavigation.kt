package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.records.Bookmark
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal data class CarJump(val entry: CarEntry, val target: PlayerSeek)

internal fun Book.mediaLayout() = MediaLayout.fromParts(parts.map {
    LayoutPart(it.id, it.durationMs.takeUnless { duration -> duration == BookMath.UNKNOWN_DURATION_MS })
})

internal fun timestamp(ms: Long, compact: Boolean = false): String {
    val seconds = ms.coerceAtLeast(0L) / 1000
    if (compact && seconds < 3600) return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

internal fun Book.carChapters(): List<CarJump> {
    if (!hasChapterNavigation()) return emptyList()
    if (hasFileChapters()) return parts.mapIndexed { index, part ->
        val name = part.title.takeUnless { it.equals(title, ignoreCase = true) }
        val entry = CarEntry(
            "chapter/$index/$id", sectionLabel(index, name, parts.size, file = true),
            part.durationMs.takeIf { it > 0L }?.let(::timestamp), playable = true,
        )
        CarJump(entry, PlayerSeek(0L, index))
    }
    return buildList {
        if (chapters.first().startMs > 0) {
            add(CarJump(CarEntry("chapter/intro/$id", "Introduction", timestamp(0L), true), PlayerSeek(0L)))
        }
        chapters.forEachIndexed { index, chapter ->
            val entry = CarEntry(
                "chapter/$index/$id", sectionLabel(index, chapter.title, chapters.size),
                timestamp(chapter.startMs), playable = true,
            )
            add(CarJump(entry, PlayerSeek(chapter.startMs)))
        }
    }
}

internal fun Book.carBookmarks(recordId: String, marks: List<Bookmark>): List<CarJump> {
    val layout = mediaLayout()
    val savedAt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    return marks.sortedByDescending { it.createdAtMs }.mapNotNull { mark ->
        if (mark.position.recordBookId != recordId) return@mapNotNull null
        val target = PositionResolver.resolve(mark.position, layout) as? PositionResolution.Resolved
            ?: return@mapNotNull null
        val position = wholeBookPosition(target.partIndex, target.offsetMs)
        val marker = chapters.indexOfLast { it.startMs <= position }.takeIf { it >= 0 }
        val name = mark.title?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (hasChapterNavigation()) compactCarLabel(sectionTitle(target.partIndex, marker)) else null
        val track = if (totalDurationMs > 0) null else "Track ${target.partIndex + 1}"
        val time = timestamp(if (track == null) position else target.offsetMs)
        val title = listOfNotNull(track, time, name?.takeUnless { it == track }).joinToString(" · ")
        val entry = CarEntry("bookmark/${mark.id}/$id", title, savedAt.format(Date(mark.createdAtMs)), playable = true)
        CarJump(entry, PlayerSeek(target.offsetMs, target.partIndex))
    }
}
