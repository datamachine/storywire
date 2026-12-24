package app.storywire.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.storywire.model.Book

/**
 * Builds the Media3 playlist for a book. Each [app.storywire.model.BookPart] becomes one
 * [MediaItem]; ExoPlayer transitions between them seamlessly while the app tracks whole-book
 * position on top.
 *
 * Source-backed parts are resolved by the service-owned remote playback layer before Media3
 * receives a playable item. They must never be converted into token-bearing MediaItems here.
 */
object MediaItems {

    private const val CATALOG_BOOK_ID = "app.storywire.playback.catalog_book_id"
    private const val PART_ID = "app.storywire.playback.part_id"

    fun forResolvedSession(
        book: Book,
        session: ResolvedPlaybackSession,
    ): List<MediaItem> {
        require(book.parts.size == session.parts.size) { "Resolved playback changed the part count" }
        require(session.parts.all { it.uri.encodedQuery == null && it.uri.encodedFragment == null }) {
            "Resolved playback URI must not contain a query or fragment"
        }
        return session.parts.mapIndexed { index, part ->
            val stablePart = book.parts[index]
            val metadata = metadata(
                title = part.title,
                author = book.author,
                albumTitle = book.title,
                trackNumber = index + 1,
                extras = identityExtras(book.id, stablePart.id),
            )
            MediaItem.Builder()
                .setMediaId(stablePart.id)
                .setUri(part.uri)
                .setMediaMetadata(metadata)
                .build()
        }
    }

    fun forBook(book: Book): List<MediaItem> = book.parts.mapIndexed { index, part ->
        val metadata = MediaMetadata.Builder()
            .setTitle(part.title)
            .setArtist(book.author)
            .setAlbumTitle(book.title)
            .setTrackNumber(index + 1)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(identityExtras(book.id, part.id))
            .apply { book.cover?.let { setArtworkUri(it) } }
            .build()

        MediaItem.Builder()
            .setMediaId(part.id)
            .setUri(part.resource.localUriOrNull())
            .setMediaMetadata(metadata)
            .build()
    }

    /** Builds a playlist from the verified local realization of every catalog part. */
    fun forLocalBook(book: Book, uris: List<android.net.Uri>): List<MediaItem> {
        require(uris.size == book.parts.size) { "Offline audio part count changed" }
        return book.parts.mapIndexed { index, part ->
            val metadata = MediaMetadata.Builder()
                .setTitle(part.title)
                .setArtist(book.author)
                .setAlbumTitle(book.title)
                .setTrackNumber(index + 1)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setExtras(identityExtras(book.id, part.id))
                .apply { book.cover?.let { setArtworkUri(it) } }
                .build()
            MediaItem.Builder()
                .setMediaId(part.id)
                .setUri(uris[index])
                .setMediaMetadata(metadata)
                .build()
        }
    }

    internal fun catalogBookId(item: MediaItem): String? =
        item.mediaMetadata.extras?.getString(CATALOG_BOOK_ID)

    internal fun partId(item: MediaItem): String? =
        item.mediaMetadata.extras?.getString(PART_ID)

    private fun metadata(
        title: String,
        author: String?,
        albumTitle: String,
        trackNumber: Int,
        extras: Bundle,
    ) = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(author)
        .setAlbumTitle(albumTitle)
        .setTrackNumber(trackNumber)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setExtras(extras)
        .build()

    private fun identityExtras(catalogBookId: String, partId: String) = Bundle().apply {
        putString(CATALOG_BOOK_ID, catalogBookId)
        putString(PART_ID, partId)
    }

    private fun app.storywire.model.PlaybackResource.localUriOrNull() = when (this) {
        is app.storywire.model.PlaybackResource.Local -> uri
        is app.storywire.model.PlaybackResource.Source ->
            throw IllegalStateException("Source playback requires service resolution")
    }
}
