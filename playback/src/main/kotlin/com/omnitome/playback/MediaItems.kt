package com.omnitome.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.omnitome.model.Book

/**
 * Builds the Media3 playlist for a book. Each [com.omnitome.model.BookPart] becomes one
 * [MediaItem]; ExoPlayer transitions between them seamlessly while the app tracks whole-book
 * position on top.
 *
 * Source-backed parts are resolved by the service-owned remote playback layer before Media3
 * receives a playable item. They must never be converted into token-bearing MediaItems here.
 */
object MediaItems {

    fun forResolvedSession(
        title: String,
        author: String?,
        session: ResolvedPlaybackSession,
    ): List<MediaItem> = session.parts.mapIndexed { index, part ->
        val metadata = MediaMetadata.Builder()
            .setTitle(part.title)
            .setArtist(author)
            .setAlbumTitle(title)
            .setTrackNumber(index + 1)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()
        MediaItem.Builder()
            .setMediaId(part.ref.audioFileId)
            .setUri(part.uri)
            .setMediaMetadata(metadata)
            .build()
    }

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
            .setUri(part.resource.localUriOrNull())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun com.omnitome.model.PlaybackResource.localUriOrNull() = when (this) {
        is com.omnitome.model.PlaybackResource.Local -> uri
        is com.omnitome.model.PlaybackResource.Source ->
            throw IllegalStateException("Source playback requires service resolution")
    }
}
