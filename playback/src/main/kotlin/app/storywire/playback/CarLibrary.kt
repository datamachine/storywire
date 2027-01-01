package app.storywire.playback

import android.net.Uri
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import app.storywire.model.Book

data class CarEntry(val id: String, val title: String, val subtitle: String? = null, val playable: Boolean = false)
data class CarSelection(
    val book: Book,
    val speed: Float,
    val positionMs: Long,
    val partIndex: Int,
    val partOffsetMs: Long,
)

internal fun CarEntry.mediaItem(artworkRoot: Uri): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(subtitle)
            .setArtworkUri(if (playable && id.startsWith("book/")) artworkRoot.buildUpon().appendPath(id.removePrefix("book/")).build() else null)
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
    CarEntry("chapters", "Chapters"),
    CarEntry("bookmarks", "Bookmarks"),
    CarEntry("up-next", "Up Next"),
    CarEntry("favorites", "Favorites"),
    CarEntry("recent", "Recently Added"),
    CarEntry("authors", "Authors"),
    CarEntry("series", "Series"),
)

/** Only the library callback may resolve an opaque catalog selection. Never accept controller URIs. */
@androidx.media3.common.util.UnstableApi
internal class CatalogPlayer(player: RecordingPlayer) : androidx.media3.common.ForwardingPlayer(player) {
    private val metadataListeners = mutableSetOf<Player.Listener>()
    private var dashboard: SessionDisplay? = null

    override fun addListener(listener: Player.Listener) {
        super.addListener(listener)
        metadataListeners.add(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        super.removeListener(listener)
        metadataListeners.remove(listener)
    }

    override fun getMediaMetadata(): MediaMetadata {
        val metadata = super.getMediaMetadata()
        val display = dashboard ?: return metadata
        return metadata.buildUpon()
            // Android's media card uses the artist even when displaySubtitle is present.
            .setAlbumArtist(metadata.albumArtist ?: metadata.artist)
            .setArtist(display.subtitle)
            .setDisplayTitle(display.title)
            .setSubtitle(display.subtitle)
            .setDescription(display.description)
            .build()
    }

    // Update phone and car controls without replacing playlist items or changing stored metadata.
    fun setDashboard(display: SessionDisplay?) {
        if (dashboard == display) return
        dashboard = display
        val metadata = mediaMetadata
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
        metadataListeners.toList().forEach {
            it.onMediaMetadataChanged(metadata)
            it.onEvents(this, events)
        }
    }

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
