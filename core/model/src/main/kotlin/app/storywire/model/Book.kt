package app.storywire.model

import android.net.Uri
import app.storywire.model.source.SourceBookRef

/**
 * A book in the library. Immutable; [parts] are ordered and played as one continuous whole.
 *
 * [cover] is an artwork [Uri]: a `file://`/`content://` URI for local books, and later an
 * `http(s)://` URI for remote sources. [totalDurationMs] is the whole-book duration, or
 * [BookMath.UNKNOWN_DURATION_MS] when any part's duration is unknown.
 */
data class Book(
    val id: String,
    val title: String,
    val author: String?,
    val seriesName: String?,
    val seriesPosition: Double?,
    val description: String?,
    val cover: Uri?,
    val totalDurationMs: Long,
    val parts: List<BookPart>,
    val chapters: List<Chapter>,
    val progress: PlaybackProgress?,
    val addedAtMs: Long,
    val lastPlayedAtMs: Long?,
    val sourceRef: SourceBookRef? = null,
) {
    val partCount: Int get() = parts.size

    fun wholeBookPosition(partIndex: Int, offsetMs: Long): Long =
        BookMath.wholeBookPosition(parts.map { it.durationMs }, partIndex, offsetMs)

    fun partIndexForPosition(positionMs: Long): Int =
        BookMath.partIndexForPosition(parts.map { it.durationMs }, positionMs)

    fun offsetInPart(positionMs: Long): Long =
        BookMath.offsetInPart(parts.map { it.durationMs }, positionMs)
}
