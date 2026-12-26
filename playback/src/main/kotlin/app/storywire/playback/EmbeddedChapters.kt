package app.storywire.playback

import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.storywire.model.Chapter

internal data class ChapterMarker(val title: String?, val startMs: Long, val endMs: Long)

@UnstableApi
internal fun Tracks.chapterMarkers(): List<ChapterMarker> = buildList {
    for (group in groups) {
        for (index in 0 until group.length) {
            val metadata = group.getTrackFormat(index).metadata ?: continue
            for (entryIndex in 0 until metadata.length()) {
                val entry = metadata[entryIndex]
                if (entry is androidx.media3.extractor.metadata.Chapter) {
                    add(ChapterMarker(entry.title?.value, entry.startTimeMs, entry.endTimeMs))
                }
            }
        }
    }
}

internal fun embeddedChapters(bookId: String, durationMs: Long, markers: List<ChapterMarker>): List<Chapter> {
    val ordered = markers.filter { it.startMs >= 0 && (durationMs <= 0 || it.startMs < durationMs) }
        .distinctBy { it.startMs }.sortedBy { it.startMs }
    return ordered.mapIndexed { index, marker ->
        val limit = ordered.getOrNull(index + 1)?.startMs ?: durationMs.takeIf { it > 0 }
        val end = marker.endMs.takeIf { it > marker.startMs && (limit == null || it <= limit) }
        Chapter(
            id = "$bookId:chapter:$index",
            title = marker.title?.trim()?.takeIf { it.isNotBlank() } ?: "Track ${index + 1} of ${ordered.size}",
            startMs = marker.startMs,
            endMs = end ?: limit ?: marker.startMs,
        )
    }
}
