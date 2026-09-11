package com.omnitome.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.omnitome.model.Book

/**
 * Builds the Media3 playlist for a book. Each [com.omnitome.model.BookPart] becomes one
 * [MediaItem]; ExoPlayer transitions between them seamlessly while the app tracks whole-book
 * position on top.
 *
 * A [com.omnitome.model.PlaybackResource.Remote] part is emitted with the same URI handling as a
 * local one — ExoPlayer streams a plain HTTP(S) URI out of the box. Authenticated headers live in
 * `PlaybackResource.Remote.headers` and are injected at the MediaSource.Factory level in Phase 0B
 * (a localized change in [PlaybackService], not a player redesign).
 */
object MediaItems {

    fun forBook(book: Book): List<MediaItem> = book.parts.mapIndexed { index, part ->
        val metadata = MediaMetadata.Builder()
            .setTitle(part.title)
            .setArtist(book.author)
            .setAlbumTitle(book.title)
            .setTrackNumber(index + 1)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .apply { book.cover?.let { setArtworkUri(it) } }
            .build()

        MediaItem.Builder()
            .setMediaId(part.id)
            .setUri(part.resource.uri)
            .setMediaMetadata(metadata)
            .build()
    }
}
