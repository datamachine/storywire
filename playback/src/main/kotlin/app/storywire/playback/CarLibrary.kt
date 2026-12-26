package app.storywire.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.storywire.model.Book

data class CarEntry(val id: String, val title: String, val subtitle: String? = null, val playable: Boolean = false)
data class CarSelection(val book: Book, val speed: Float)

internal fun CarEntry.mediaItem(artworkRoot: Uri): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(subtitle)
            .setArtworkUri(if (playable) artworkRoot.buildUpon().appendPath(id.removePrefix("book/")).build() else null)
            .setIsPlayable(playable)
            .setIsBrowsable(!playable)
            .setMediaType(if (playable) MediaMetadata.MEDIA_TYPE_AUDIO_BOOK else MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .build(),
    ).build()

internal val carRoot = CarEntry("root", "Storywire")
internal val carFolders = listOf(
    CarEntry("continue", "Continue Listening"),
    CarEntry("offline", "Downloads"),
    CarEntry("queue", "Listen Later"),
    CarEntry("favorites", "Favorites"),
    CarEntry("recent", "Recently Added"),
    CarEntry("authors", "Authors"),
    CarEntry("series", "Series"),
)

/** Only the library callback may resolve an opaque catalog selection. Never accept controller URIs. */
@androidx.media3.common.util.UnstableApi
internal class CatalogPlayer(player: RecordingPlayer) : androidx.media3.common.ForwardingPlayer(player) {
    val handledSelection = MediaItem.Builder().setMediaId("storywire:handled").build()

    override fun getAvailableCommands() = super.getAvailableCommands().buildUpon()
        .add(androidx.media3.common.Player.COMMAND_SET_MEDIA_ITEM).build()

    override fun isCommandAvailable(command: Int) = command == androidx.media3.common.Player.COMMAND_SET_MEDIA_ITEM ||
        super.isCommandAvailable(command)

    // onSetMediaItems has already installed the service-owned playlist under the transition lock.
    private fun acknowledge(item: MediaItem?) {
        require(item === handledSelection)
    }

    override fun setMediaItem(mediaItem: MediaItem) = acknowledge(mediaItem)
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = acknowledge(mediaItem)
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) = acknowledge(mediaItem)
    override fun setMediaItems(mediaItems: List<MediaItem>) = acknowledge(mediaItems.singleOrNull())
    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) = acknowledge(mediaItems.singleOrNull())
    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) =
        acknowledge(mediaItems.singleOrNull())
}
