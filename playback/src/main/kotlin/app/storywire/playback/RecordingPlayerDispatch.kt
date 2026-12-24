package app.storywire.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.storywire.model.records.RecordBook

internal data class RecordingPlayerSnapshot(
    val catalogBookId: String,
    val partId: String,
    val mediaItemIndex: Int,
    val offsetMs: Long,
    val isPlaying: Boolean,
    val playWhenReady: Boolean,
    val buffering: Boolean,
    val ended: Boolean,
    val dispatchGeneration: Long = 0L,
)

internal data class RecordingBookLoadResult(
    val recordBook: RecordBook,
    val destination: RecordingPlayerSnapshot,
    val wasPlaying: Boolean,
)

/** Small player boundary used by the ordered navigation adapter and its deterministic tests. */
internal interface RecordingPlayerDispatch {
    suspend fun snapshot(): RecordingPlayerSnapshot?
    suspend fun resolve(request: RecordingSeekRequest): RecordingPlayerSnapshot?
    suspend fun dispatch(request: RecordingSeekRequest)

    /** Restores the transport intent captured before an undoable navigation. */
    suspend fun setPlaying(playing: Boolean) = Unit

    /** Synchronous application-looper snapshot used by service teardown when available. */
    fun snapshotNow(): RecordingPlayerSnapshot? = null

    /** Snapshot a Media3 callback position when the concrete dispatch can decode its metadata. */
    fun snapshot(position: Player.PositionInfo): RecordingPlayerSnapshot? = null

    /** Starts a correlated dispatch; legacy test doubles may use the basic dispatch implementation. */
    suspend fun dispatch(
        request: RecordingSeekRequest,
        origin: RecordingPlayerSnapshot,
        requested: RecordingPlayerSnapshot,
    ): Long {
        dispatch(request)
        return 0L
    }

    /** Dispatches after installing its generation, allowing synchronous callbacks to correlate. */
    suspend fun dispatch(
        request: RecordingSeekRequest,
        origin: RecordingPlayerSnapshot,
        requested: RecordingPlayerSnapshot,
        onGenerationReserved: (Long) -> Unit,
    ) {
        val generation = dispatch(request, origin, requested)
        onGenerationReserved(generation)
    }

    /** Identifies which dispatch produced a discontinuity callback, when the adapter can know it. */
    fun callbackGeneration(
        origin: RecordingPlayerSnapshot?,
        actual: RecordingPlayerSnapshot?,
    ): Long? = null

    suspend fun stopAndClear()

    /** Synchronous application-looper stop used by service teardown when available. */
    fun stopAndClearNow() = Unit

    /** Installs a fully prepared playlist on the player's application looper. */
    suspend fun replacePlaylist(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ) {
        error("Playlist replacement is not supported by this player dispatch")
    }
}
