package app.storywire.playback

import android.os.Handler
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.storywire.model.Book
import app.storywire.model.TransportSettings
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** MediaSession-facing player that routes every Media3 navigation entry point through recording. */
@UnstableApi
internal class RecordingPlayer(
    private val delegate: Player,
    coordinator: RecordingCoordinator,
    private val scope: CoroutineScope,
    clock: RecordingClock = SystemRecordingClock,
    operationIdSupplier: () -> String = { UUID.randomUUID().toString() },
    private val onExternalStop: (() -> Unit)? = null,
    private val onNavigationCompleted: ((PlaybackNavigationEvent) -> Unit)? = null,
    private val contextRewindEnabled: () -> Boolean = { false },
    private val contextRewindNowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    dispatchOverride: RecordingPlayerDispatch? = null,
    private val transport: (() -> TransportSettings)? = null,
) : ForwardingPlayer(delegate) {
    private val dispatch = dispatchOverride ?: Media3RecordingPlayerDispatch(delegate)
    private val navigation = RecordingNavigationDispatcher(
        coordinator,
        dispatch,
        scope,
        clock,
        onNavigationCompleted = onNavigationCompleted,
    )
    private val nextOperationId = operationIdSupplier

    @Volatile
    private var rebuildingPlaylist = false
    private var lastPlayWhenReady = false
    private var breakStartedAtMs: Long? = null
    private var explicitPositionSelected = false
    private var contextRewindInFlight = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (rebuildingPlaylist) return
            scope.launch { navigation.observeCurrent() }
        }

        private var interrupted = false

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (rebuildingPlaylist || !delegate.playWhenReady) return
            if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                interrupted = true
                onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
            } else if (interrupted && playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                interrupted = false
                onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (rebuildingPlaylist) return
            if (!playWhenReady) {
                if (!delegate.playWhenReady) interrupted = false
                if (lastPlayWhenReady && !contextRewindInFlight) {
                    breakStartedAtMs = contextRewindNowMs()
                }
                lastPlayWhenReady = false
                scope.launch { navigation.observeCurrent(playWhenReadyCause(reason)) }
                return
            }
            val current = navigation.currentBook()
            val snapshot = dispatch.snapshotNow()
            val partIndex = snapshot?.mediaItemIndex ?: -1
            val wholePosition = if (current != null && partIndex in current.parts.indices && snapshot != null) {
                current.wholeBookPosition(partIndex, snapshot.offsetMs)
            } else {
                0L
            }
            val amount = PlaybackPolicy.contextRewindAmount(
                pausedDurationMs = breakStartedAtMs?.let { contextRewindNowMs() - it } ?: -1L,
                enabled = contextRewindEnabled(),
                explicitPositionSelected = explicitPositionSelected,
                isComplete = current?.let { PlaybackPolicy.isComplete(it, wholePosition) } ?: false,
            )
            if (amount > 0L && current != null && !contextRewindInFlight) {
                contextRewindInFlight = true
                lastPlayWhenReady = false
                delegate.playWhenReady = false
                scope.launch {
                    val applied = runCatching { navigation.rewindForContext(amount) }.getOrNull()
                    breakStartedAtMs = null
                    explicitPositionSelected = false
                    contextRewindInFlight = false
                    dispatch.setPlaying(true)
                    lastPlayWhenReady = true
                    navigation.observeCurrent(if (applied != null) "context_rewind" else "context_rewind_failed")
                }
                return
            }
            breakStartedAtMs = null
            explicitPositionSelected = false
            lastPlayWhenReady = true
            scope.launch { navigation.observeCurrent(playWhenReadyCause(reason)) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (rebuildingPlaylist) return
            val cause = discontinuityCause(reason)
            if (cause != "context_rewind" &&
                reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
                reason != Player.DISCONTINUITY_REASON_INTERNAL
            ) {
                breakStartedAtMs = null
                explicitPositionSelected = true
            }
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION ||
                reason == Player.DISCONTINUITY_REASON_REMOVE ||
                reason == Player.DISCONTINUITY_REASON_INTERNAL ||
                reason == Player.DISCONTINUITY_REASON_SILENCE_SKIP
            ) {
                scope.launch { navigation.observeCurrent(cause) }
                return
            }
            val originSnapshot = dispatch.snapshot(oldPosition)
            val actualSnapshot = dispatch.snapshot(newPosition)
            navigation.onPositionDiscontinuity(
                originSnapshot,
                actualSnapshot,
                cause,
                dispatch.callbackGeneration(originSnapshot, actualSnapshot),
            )
        }
    }

    init {
        delegate.addListener(listener)
        scope.launch {
            while (isActive) {
                delay(CHECKPOINT_SAMPLE_MS)
                navigation.checkpointCurrent()
            }
        }
    }

    suspend fun load(book: Book): RecordBook = navigation.load(book)
    /** Read the live position after verification and queued seeks, on the player looper. */
    suspend fun switchToDownload(book: Book, items: List<MediaItem>): Boolean =
        navigation.switchSource(book.id) {
            withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                rebuildingPlaylist = true
                try {
                    delegate.switchToVerifiedParts(book.id, items)
                } finally {
                    rebuildingPlaylist = false
                }
            }
        }


    suspend fun replacePlaylist(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ) {
        breakStartedAtMs = null
        explicitPositionSelected = false
        lastPlayWhenReady = startPlaying
        rebuildingPlaylist = true
        try {
            navigation.replacePlaylist(mediaItems, startIndex, startPositionMs, speed, startPlaying)
        } finally {
            rebuildingPlaylist = false
        }
    }

    /** Flushes the outgoing recording before changing identity and playlist. */
    suspend fun replaceBook(
        book: Book,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ): RecordingBookLoadResult {
        breakStartedAtMs = null
        explicitPositionSelected = false
        lastPlayWhenReady = startPlaying
        rebuildingPlaylist = true
        return try {
            navigation.replaceBook(book, mediaItems, startIndex, startPositionMs, speed, startPlaying)
        } finally {
            rebuildingPlaylist = false
        }
    }

    suspend fun recordedSeek(
        request: RecordingSeekRequest,
        canSeek: suspend () -> Boolean = { true },
    ): Result<HistoryEvent> = navigation.seek(request) {
        if (!canSeek()) return@seek false
        if (request.cause != "context_rewind") {
            breakStartedAtMs = null
            explicitPositionSelected = true
        }
        true
    }

    suspend fun undo(operationId: String): Result<HistoryEvent> = navigation.undo(operationId)

    suspend fun stopAndFlush(
        snapshot: RecordingPlayerSnapshot? = null,
        clearPlayer: Boolean = true,
    ) = navigation.stopAndFlush(snapshot, clearPlayer)

    /** Captures player state synchronously from the caller's application-looper callback. */
    fun captureSnapshot(): RecordingPlayerSnapshot? = dispatch.snapshotNow()

    /** Stops and clears the delegate synchronously from its application looper. */
    fun stopAndClearNow() = dispatch.stopAndClearNow()

    suspend fun currentPosition(): SavedPosition? = navigation.currentPosition()

    fun currentBook(): Book? = navigation.currentBook()

    suspend fun clearHistory(recordBookId: String) = navigation.clearHistory(recordBookId)

    fun close() {
        delegate.removeListener(listener)
    }

    // Playlist ownership stays in PlaybackService. MediaSession normally enforces this through
    // the negotiated player commands, but keep the forwarding player safe if a caller reaches it
    // directly or a stale controller invokes a command after reconnecting.
    override fun isCommandAvailable(command: Int): Boolean =
        !PlaybackCommandPolicy.isPlaylistMutation(command) &&
            (super.isCommandAvailable(command) || command in skipByTimeNavigationCommands())

    override fun getAvailableCommands(): Player.Commands {
        val commands = PlaybackCommandPolicy.withoutPlaylistMutation(super.getAvailableCommands())
        val skipCommands = skipByTimeNavigationCommands()
        if (skipCommands.isEmpty()) return commands
        return commands.buildUpon().apply { skipCommands.forEach(::add) }.build()
    }

    private fun skipByTimeNavigationCommands(): Set<Int> =
        PlaybackCommandPolicy.skipByTimeNavigationCommands(
            skipInsteadOfParts = transport?.invoke()?.skipInsteadOfParts == true,
            canSeekForward = super.isCommandAvailable(Player.COMMAND_SEEK_FORWARD),
            canSeekBack = super.isCommandAvailable(Player.COMMAND_SEEK_BACK),
        )

    override fun setMediaItems(mediaItems: List<MediaItem>) = rejectPlaylistMutation()

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) =
        rejectPlaylistMutation()

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) =
        rejectPlaylistMutation()

    override fun setMediaItem(mediaItem: MediaItem) = rejectPlaylistMutation()

    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) = rejectPlaylistMutation()

    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = rejectPlaylistMutation()

    override fun addMediaItem(mediaItem: MediaItem) = rejectPlaylistMutation()

    override fun addMediaItem(index: Int, mediaItem: MediaItem) = rejectPlaylistMutation()

    override fun addMediaItems(mediaItems: List<MediaItem>) = rejectPlaylistMutation()

    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) = rejectPlaylistMutation()

    override fun moveMediaItem(currentIndex: Int, newIndex: Int) = rejectPlaylistMutation()

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) = rejectPlaylistMutation()

    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) = rejectPlaylistMutation()

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>) =
        rejectPlaylistMutation()

    override fun removeMediaItem(index: Int) = rejectPlaylistMutation()

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) = rejectPlaylistMutation()

    override fun clearMediaItems() = rejectPlaylistMutation()

    override fun seekToDefaultPosition() = enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.DEFAULT_CURRENT, cause = "external_default"),
    )

    override fun seekToDefaultPosition(mediaItemIndex: Int) = enqueue(
        RecordingSeekRequest(
            nextOperationId(),
            RecordingSeekKind.DEFAULT_MEDIA_ITEM,
            mediaItemIndex = mediaItemIndex,
            cause = "external_default",
        ),
    )

    override fun seekTo(positionMs: Long) = enqueue(
        RecordingSeekRequest(
            nextOperationId(),
            RecordingSeekKind.POSITION_CURRENT,
            positionMs = positionMs,
            cause = "external_seek",
        ),
    )

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = enqueue(
        RecordingSeekRequest.absolute(nextOperationId(), mediaItemIndex, positionMs, "external_seek"),
    )

    override fun getSeekBackIncrement(): Long = transport?.invoke()?.backMs ?: super.getSeekBackIncrement()

    override fun getSeekForwardIncrement(): Long = transport?.invoke()?.forwardMs ?: super.getSeekForwardIncrement()

    private fun skipTime(delta: Long) {
        val book = navigation.currentBook() ?: return
        val position = book.wholeBookPosition(delegate.currentMediaItemIndex, delegate.currentPosition)
        val target = (position + delta).coerceIn(0L, book.totalDurationMs.coerceAtLeast(0L))
        val index = if (book.totalDurationMs > 0L) book.partIndexForPosition(target) else delegate.currentMediaItemIndex
        val offset = if (book.totalDurationMs > 0L) book.offsetInPart(target) else (delegate.currentPosition + delta).coerceAtLeast(0L)
        enqueue(RecordingSeekRequest.absolute(nextOperationId(), index, offset, "external_skip"))
    }

    override fun seekBack() = if (transport != null) skipTime(-seekBackIncrement) else enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.BACK, cause = "external_skip_back"),
    )

    override fun seekForward() = if (transport != null) skipTime(seekForwardIncrement) else enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.FORWARD, cause = "external_skip_forward"),
    )

    override fun seekToPreviousMediaItem() = if (transport?.invoke()?.skipInsteadOfParts == true) seekBack() else enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.PREVIOUS_MEDIA_ITEM, cause = "external_previous_part"),
    )

    override fun seekToPrevious() = if (transport?.invoke()?.skipInsteadOfParts == true) seekBack() else enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.PREVIOUS, cause = "external_previous"),
    )

    override fun seekToNextMediaItem() = if (transport?.invoke()?.skipInsteadOfParts == true) seekForward() else enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.NEXT_MEDIA_ITEM, cause = "external_next_part"),
    )

    override fun seekToNext() = if (transport?.invoke()?.skipInsteadOfParts == true) seekForward() else enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.NEXT, cause = "external_next"),
    )

    override fun stop() {
        onExternalStop?.invoke() ?: scope.launch { navigation.stopAndFlush() }
    }

    private fun enqueue(request: RecordingSeekRequest) {
        scope.launch { navigation.seek(request) }
    }

    private fun rejectPlaylistMutation(): Nothing =
        throw UnsupportedOperationException("Playlist mutation is owned by PlaybackService")

    private fun playWhenReadyCause(reason: Int): String = when (reason) {
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "audio_focus"
        Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "audio_becoming_noisy"
        Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "external_control"
        Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "end_of_media"
        Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "suppressed"
        else -> "user"
    }

    private fun discontinuityCause(reason: Int): String = when (reason) {
        Player.DISCONTINUITY_REASON_SEEK -> "seek"
        Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> "seek_adjustment"
        Player.DISCONTINUITY_REASON_SKIP -> "external_skip"
        Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> "part_transition"
        Player.DISCONTINUITY_REASON_REMOVE -> "playlist_change"
        Player.DISCONTINUITY_REASON_INTERNAL -> "internal"
        Player.DISCONTINUITY_REASON_SILENCE_SKIP -> "silence_skip"
        else -> "external_seek"
    }

    private companion object {
        const val CHECKPOINT_SAMPLE_MS = 10_000L
    }
}

/** Returned by [PlaybackController.undo] when there is no live target to recover. */
class UndoUnavailableException : IllegalStateException("No immediate Undo target is available")

@UnstableApi
private class Media3RecordingPlayerDispatch(
    private val player: Player,
) : RecordingPlayerDispatch {
    private val dispatcher = Handler(player.applicationLooper).asCoroutineDispatcher("recording-player")
    private var nextDispatchGeneration = 0L
    private val dispatchCorrelations = ArrayDeque<DispatchCorrelation>()

    override suspend fun snapshot(): RecordingPlayerSnapshot? = withContext(dispatcher) {
        snapshotNow()
    }

    override fun snapshotNow(): RecordingPlayerSnapshot? {
        val item = player.currentMediaItem ?: return null
        return item.snapshot(player.currentMediaItemIndex, player.currentPosition, player)
    }

    override fun snapshot(position: Player.PositionInfo): RecordingPlayerSnapshot? {
        val item = position.mediaItem ?: return null
        return item.snapshot(
            mediaItemIndex = position.mediaItemIndex,
            positionMs = position.positionMs,
            player = player,
        )
    }

    override fun callbackGeneration(
        origin: RecordingPlayerSnapshot?,
        actual: RecordingPlayerSnapshot?,
    ): Long? {
        if (origin == null || actual == null) return null
        return dispatchCorrelations
            .asSequence()
            .filter { it.origin.sameMediaItem(origin) && it.destination.sameMediaItem(actual) }
            .minWithOrNull(
                compareBy<DispatchCorrelation> {
                    kotlin.math.abs(it.destination.offsetMs - actual.offsetMs)
                }.thenByDescending { it.generation },
            )
            ?.generation
    }

    override suspend fun resolve(request: RecordingSeekRequest): RecordingPlayerSnapshot? = withContext(dispatcher) {
        if (player.mediaItemCount == 0) return@withContext null
        val currentIndex = player.currentMediaItemIndex.coerceIn(0, player.mediaItemCount - 1)
        val resolved = resolveRecordingSeek(
            request,
            RecordingNavigationState(
                currentMediaItemIndex = currentIndex,
                currentPositionMs = player.currentPosition,
                currentDurationMs = player.duration,
                seekBackIncrementMs = player.seekBackIncrement,
                seekForwardIncrementMs = player.seekForwardIncrement,
                previousMediaItemIndex = player.previousMediaItemIndex,
                nextMediaItemIndex = player.nextMediaItemIndex,
                maxSeekToPreviousPositionMs = player.maxSeekToPreviousPosition,
            ),
        ) ?: return@withContext null
        if (resolved.mediaItemIndex !in 0 until player.mediaItemCount) return@withContext null
        player.getMediaItemAt(resolved.mediaItemIndex)
            .snapshot(resolved.mediaItemIndex, resolved.offsetMs, player)
    }

    override suspend fun dispatch(request: RecordingSeekRequest) = withContext(dispatcher) {
        dispatchPlayer(request)
    }

    override suspend fun setPlaying(playing: Boolean) = withContext(dispatcher) {
        player.playWhenReady = playing
    }

    override suspend fun dispatch(
        request: RecordingSeekRequest,
        origin: RecordingPlayerSnapshot,
        requested: RecordingPlayerSnapshot,
    ): Long = withContext(dispatcher) {
        val generation = registerDispatchCorrelation(origin, requested)
        dispatchPlayer(request)
        generation
    }

    override suspend fun dispatch(
        request: RecordingSeekRequest,
        origin: RecordingPlayerSnapshot,
        requested: RecordingPlayerSnapshot,
        onGenerationReserved: (Long) -> Unit,
    ) = withContext(dispatcher) {
        val generation = registerDispatchCorrelation(origin, requested)
        onGenerationReserved(generation)
        dispatchPlayer(request)
    }

    private fun registerDispatchCorrelation(
        origin: RecordingPlayerSnapshot,
        requested: RecordingPlayerSnapshot,
    ): Long {
        val generation = ++nextDispatchGeneration
        dispatchCorrelations += DispatchCorrelation(generation, origin, requested)
        while (dispatchCorrelations.size > MAX_DISPATCH_CORRELATIONS) {
            dispatchCorrelations.removeFirst()
        }
        return generation
    }

    private fun dispatchPlayer(request: RecordingSeekRequest) {
        when (request.kind) {
            RecordingSeekKind.DEFAULT_CURRENT -> player.seekToDefaultPosition()
            RecordingSeekKind.DEFAULT_MEDIA_ITEM -> player.seekToDefaultPosition(requireNotNull(request.mediaItemIndex))
            RecordingSeekKind.POSITION_CURRENT -> player.seekTo(requireNotNull(request.positionMs))
            RecordingSeekKind.POSITION_MEDIA_ITEM -> player.seekTo(
                requireNotNull(request.mediaItemIndex),
                requireNotNull(request.positionMs),
            )
            RecordingSeekKind.BACK -> player.seekBack()
            RecordingSeekKind.FORWARD -> player.seekForward()
            RecordingSeekKind.PREVIOUS_MEDIA_ITEM -> player.seekToPreviousMediaItem()
            RecordingSeekKind.PREVIOUS -> player.seekToPrevious()
            RecordingSeekKind.NEXT_MEDIA_ITEM -> player.seekToNextMediaItem()
            RecordingSeekKind.NEXT -> player.seekToNext()
        }
    }

    override suspend fun stopAndClear() = withContext(dispatcher) {
        stopAndClearNow()
    }

    override suspend fun replacePlaylist(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ) = withContext(dispatcher) {
        player.setMediaItems(mediaItems, startIndex, startPositionMs.coerceAtLeast(0L))
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.playWhenReady = startPlaying
    }

    override fun stopAndClearNow() {
        player.stop()
        player.clearMediaItems()
    }

    private fun MediaItem.snapshot(
        mediaItemIndex: Int,
        positionMs: Long,
        player: Player,
    ): RecordingPlayerSnapshot? {
        val catalogBookId = MediaItems.catalogBookId(this) ?: return null
        val partId = MediaItems.partId(this) ?: return null
        return RecordingPlayerSnapshot(
            catalogBookId = catalogBookId,
            partId = partId,
            mediaItemIndex = mediaItemIndex,
            offsetMs = positionMs.coerceAtLeast(0L),
            isPlaying = player.isPlaying,
            playWhenReady = player.playWhenReady,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            ended = player.playbackState == Player.STATE_ENDED,
        )
    }

    private data class DispatchCorrelation(
        val generation: Long,
        val origin: RecordingPlayerSnapshot,
        val destination: RecordingPlayerSnapshot,
    )

    private fun RecordingPlayerSnapshot.sameCoordinates(other: RecordingPlayerSnapshot): Boolean =
        catalogBookId == other.catalogBookId &&
            partId == other.partId &&
            mediaItemIndex == other.mediaItemIndex &&
            offsetMs == other.offsetMs

    private fun RecordingPlayerSnapshot.sameMediaItem(other: RecordingPlayerSnapshot): Boolean =
        catalogBookId == other.catalogBookId &&
            partId == other.partId &&
            mediaItemIndex == other.mediaItemIndex

    private companion object {
        const val MAX_DISPATCH_CORRELATIONS = 16
    }
}

/** Runs on the application looper after the recording and service ownership checks. */
internal fun Player.switchToVerifiedParts(bookId: String, items: List<MediaItem>): Boolean {
    val current = currentMediaItem ?: return false
    if (MediaItems.catalogBookId(current) != bookId || playbackState == Player.STATE_ENDED ||
        mediaItemCount != items.size || items.indices.any {
            MediaItems.catalogBookId(items[it]) != bookId || getMediaItemAt(it).mediaId != items[it].mediaId
        }
    ) return false
    // Preserve transport and playback parameters. The original player retains audio focus.
    setMediaItems(items, currentMediaItemIndex, currentPosition)
    prepare()
    return true
}
