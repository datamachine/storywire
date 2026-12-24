package app.storywire.model

import android.net.Uri

/**
 * One playable file/resource belonging to a book. A book may consist of a single part
 * (one M4B/MP3/M4A) or many parts (a folder of numbered files) played as one continuous whole.
 */
data class BookPart(
    val id: String,
    val title: String,
    val index: Int,
    val durationMs: Long,
    val resource: PlaybackResource,
)
