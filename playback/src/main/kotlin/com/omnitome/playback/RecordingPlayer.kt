package com.omnitome.playback

import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.omnitome.model.Book
import com.omnitome.model.BookMath
import com.omnitome.model.PlaybackProgress
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.SavedPosition
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val DEFAULT_UNDO_TIMEOUT_MS = 8_000L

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

internal enum class RecordingSeekKind {
    DEFAULT_CURRENT,
    DEFAULT_MEDIA_ITEM,
    POSITION_CURRENT,
    POSITION_MEDIA_ITEM,
    BACK,
    FORWARD,
    PREVIOUS_MEDIA_ITEM,
    PREVIOUS,
    NEXT_MEDIA_ITEM,
    NEXT,
}

internal data class RecordingSeekRequest(
    val operationId: String,
    val kind: RecordingSeekKind,
    val mediaItemIndex: Int? = null,
    val positionMs: Long? = null,
    val cause: String,
    val recovery: Boolean = false,
    val relatedEventId: String? = null,
    val contextRewindMs: Long? = null,
) {
    init {
        require(operationId.isNotBlank()) { "Navigation operation ID must not be blank" }
        require(cause.isNotBlank()) { "Navigation cause must not be blank" }
    }

    companion object {
        fun absolute(
            operationId: String,
            mediaItemIndex: Int,
            positionMs: Long,
            cause: String,
            recovery: Boolean = false,
            relatedEventId: String? = null,
            contextRewindMs: Long? = null,
        ) = RecordingSeekRequest(
            operationId = operationId,
            kind = RecordingSeekKind.POSITION_MEDIA_ITEM,
            mediaItemIndex = mediaItemIndex,
            positionMs = positionMs,
            cause = cause,
            recovery = recovery,
            relatedEventId = relatedEventId,
            contextRewindMs = contextRewindMs,
        )
    }
}

/** Player navigation values needed to resolve a recording seek without touching Media3. */
internal data class RecordingNavigationState(
    val currentMediaItemIndex: Int,
    val currentPositionMs: Long,
    val currentDurationMs: Long,
    val seekBackIncrementMs: Long,
    val seekForwardIncrementMs: Long,
    val previousMediaItemIndex: Int,
    val nextMediaItemIndex: Int,
    val maxSeekToPreviousPositionMs: Long,
)

internal data class RecordingSeekResolution(
    val mediaItemIndex: Int,
    val offsetMs: Long,
)

/** Resolves the same destination coordinates that the Media3 navigation operation will request. */
internal fun resolveRecordingSeek(
    request: RecordingSeekRequest,
    state: RecordingNavigationState,
): RecordingSeekResolution? {
    val currentIndex = state.currentMediaItemIndex
    val currentPosition = state.currentPositionMs.coerceAtLeast(0L)
    val currentDuration = state.currentDurationMs
    val current = { offsetMs: Long ->
        RecordingSeekResolution(currentIndex, offsetMs.coerceAtLeast(0L))
    }
    return when (request.kind) {
        RecordingSeekKind.DEFAULT_CURRENT -> current(0L)
        RecordingSeekKind.DEFAULT_MEDIA_ITEM ->
            RecordingSeekResolution(requireNotNull(request.mediaItemIndex), 0L)
        RecordingSeekKind.POSITION_CURRENT -> current(requireNotNull(request.positionMs))
        RecordingSeekKind.POSITION_MEDIA_ITEM -> RecordingSeekResolution(
            requireNotNull(request.mediaItemIndex),
            requireNotNull(request.positionMs).coerceAtLeast(0L),
        )
        RecordingSeekKind.BACK -> current(currentPosition - state.seekBackIncrementMs)
        RecordingSeekKind.FORWARD -> {
            val requested = currentPosition + state.seekForwardIncrementMs
            val resolved = if (currentDuration != C.TIME_UNSET) {
                requested.coerceAtMost(currentDuration)
            } else {
                requested
            }
            current(resolved)
        }
        RecordingSeekKind.PREVIOUS_MEDIA_ITEM -> state.previousMediaItemIndex
            .takeUnless { it == C.INDEX_UNSET }
            ?.let { RecordingSeekResolution(it, 0L) }
        RecordingSeekKind.PREVIOUS -> if (
            state.previousMediaItemIndex != C.INDEX_UNSET &&
                currentPosition <= state.maxSeekToPreviousPositionMs
        ) {
            RecordingSeekResolution(state.previousMediaItemIndex, 0L)
        } else {
            current(0L)
        }
        RecordingSeekKind.NEXT_MEDIA_ITEM, RecordingSeekKind.NEXT -> state.nextMediaItemIndex
            .takeUnless { it == C.INDEX_UNSET }
            ?.let { RecordingSeekResolution(it, 0L) }
    }
}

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

/**
 * Serializes seek intent persistence, player dispatch, and callback finalization.
 *
 * It never holds the player's application looper while waiting for storage. The concrete dispatch
 * implementation hops to that looper only for the short snapshot and player calls.
 */
internal class RecordingNavigationDispatcher(
    private val coordinator: RecordingCoordinator,
    private val target: RecordingPlayerDispatch,
    private val scope: CoroutineScope,
    private val clock: RecordingClock = SystemRecordingClock,
    private val operationTimeoutMs: Long = 1_000L,
    private val undoPolicy: UndoPolicy = UndoPolicy(),
    private val undoTimeoutMs: Long = DEFAULT_UNDO_TIMEOUT_MS,
    private val onNavigationCompleted: ((PlaybackNavigationEvent) -> Unit)? = null,
) {
    private val operations = Mutex()
    private val inFlight = AtomicReference<PendingCallback?>(null)

    @Volatile
    private var loaded: LoadedRecordingBook? = null

    suspend fun load(book: Book): RecordBook = operations.withLock {
        undoPolicy.invalidate()
        val record = coordinator.load(book)
        loaded = LoadedRecordingBook(book, record)
        record
    }

    /**
     * Flushes the outgoing recording from a fresh player snapshot and installs the next
     * recording/playlist while holding the same operation lock used by seeks and stop.
     */
    suspend fun replaceBook(
        book: Book,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ): RecordingBookLoadResult = operations.withLock {
        val current = loaded
        val latest = target.snapshot()
        val outgoing = if (current != null && latest != null && latest.belongsTo(current)) {
            latest.toObservation(current, stopped = true, reason = "stop")
        } else {
            null
        }
        val prepared = coordinator.prepareLoad(book)
        target.replacePlaylist(mediaItems, startIndex, startPositionMs, speed, startPlaying)
        val record = coordinator.commitLoad(book, prepared, outgoing)
        loaded = LoadedRecordingBook(book, record)
        undoPolicy.invalidate()
        observeCurrent("load")
        RecordingBookLoadResult(
            recordBook = record,
            destination = requireNotNull(target.snapshot()) { "The player has no loaded destination" },
            wasPlaying = latest?.isPlaying ?: false,
        )
    }

    suspend fun replacePlaylist(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ) = operations.withLock {
        target.replacePlaylist(mediaItems, startIndex, startPositionMs, speed, startPlaying)
        observeCurrent("load")
    }

    suspend fun observeCurrent(reason: String? = null) {
        val current = loaded ?: return
        val snapshot = target.snapshot() ?: return
        if (!snapshot.belongsTo(current)) return
        coordinator.observe(snapshot.toObservation(current, reason = reason))
    }

    suspend fun checkpointCurrent() {
        val current = loaded ?: return
        val snapshot = target.snapshot() ?: return
        if (!snapshot.belongsTo(current)) return
        val position = snapshot.toSavedPosition(current)
        coordinator.observe(snapshot.toObservation(current))
        coordinator.checkpoint(position)
    }

    suspend fun seek(request: RecordingSeekRequest): Result<HistoryEvent> = operations.withLock {
        seekLocked(request)
    }

    /** Executes an immediate Undo while retaining the same operation serialization as seeks. */
    suspend fun undo(operationId: String): Result<HistoryEvent> = operations.withLock {
        val undoTarget = undoPolicy.liveTarget(elapsedNowMs())
            ?: return@withLock Result.failure(UndoUnavailableException())
        val current = loaded
            ?: return@withLock Result.failure(UndoUnavailableException())
        if (undoTarget.bookId != current.record.id || undoTarget.origin.recordBookId != current.record.id ||
            undoTarget.origin.layoutRevision != current.record.layout.revision
        ) {
            undoPolicy.invalidate()
            return@withLock Result.failure(UndoUnavailableException())
        }
        val partIndex = current.book.parts.indexOfFirst { it.id == undoTarget.origin.partId }
        if (partIndex < 0) {
            undoPolicy.invalidate()
            return@withLock Result.failure(UndoUnavailableException())
        }
        val result = seekLocked(
            RecordingSeekRequest.absolute(
                operationId = operationId,
                mediaItemIndex = partIndex,
                positionMs = undoTarget.origin.offsetMs,
                cause = "undo",
                recovery = true,
                relatedEventId = undoTarget.eventId,
            ),
            invalidateUndoOnFailure = false,
        )
        if (result.isSuccess) {
            target.setPlaying(undoTarget.wasPlaying)
            if (undoPolicy.consumeIfCurrent(undoTarget.eventId) == null) {
                return@withLock Result.failure(UndoUnavailableException())
            }
        }
        return result
    }

    private suspend fun seekLocked(
        request: RecordingSeekRequest,
        invalidateUndoOnFailure: Boolean = true,
    ): Result<HistoryEvent> {
        val result = runCatching {
            val current = requireNotNull(loaded) { "No recording book is loaded" }
            val originSnapshot = requireNotNull(target.snapshot()) { "The player has no current media" }
            require(originSnapshot.belongsTo(current)) { "The player media belongs to another book" }
            val requestedSnapshot = requireNotNull(target.resolve(request)) { "The seek has no destination" }
            require(requestedSnapshot.belongsTo(current)) { "The seek destination belongs to another book" }

            val origin = originSnapshot.toSavedPosition(current)
            val requested = requestedSnapshot.toSavedPosition(current)
            val event = coordinator.prepareSeek(
                origin = origin,
                requested = requested,
                reason = request.cause,
                relatedEventId = request.relatedEventId,
                recovery = request.recovery,
                operationId = request.operationId,
            )
            val callback = CompletableDeferred<RecordingPlayerSnapshot>()
            val pending = PendingCallback(
                operationId = event.id,
                catalogBookId = current.book.id,
                expectedOrigin = originSnapshot,
                expectedDestination = requestedSnapshot,
                dispatchGeneration = 0L,
                callback = callback,
            )
            check(inFlight.compareAndSet(null, pending)) {
                "A navigation callback is already pending"
            }
            try {
                target.dispatch(
                    request,
                    originSnapshot,
                    requestedSnapshot,
                    onGenerationReserved = { pending.dispatchGeneration = it },
                )
            } catch (error: Throwable) {
                inFlight.set(null)
                coordinator.failSeek(event.id, "player_rejected")
                throw error
            }

            val actualSnapshot = try {
                withTimeoutOrNull(operationTimeoutMs) { callback.await() }
            } finally {
                inFlight.compareAndSet(pending, null)
            }
            if (actualSnapshot == null) {
                coordinator.failSeek(event.id, "player_timeout")
                throw IOException("Player did not confirm the seek")
            }

            val latest = target.snapshot()?.takeIf { it.belongsTo(current) } ?: actualSnapshot
            val actual = latest.toSavedPosition(current)
            coordinator.observe(latest.toObservation(current, reason = request.cause))
            val completed = coordinator.completeSeek(
                event.id,
                actual,
                latest.toProgress(current, clock.nowMs()),
            )
            if (!completed && request.recovery) {
                throw IOException("Unable to finalize recovery")
            }
            if (completed && !request.recovery) {
                undoPolicy.onSeek(
                    event = event.copy(
                        actual = actual,
                        status = com.omnitome.model.records.OperationStatus.COMPLETED,
                    ),
                    cause = request.cause,
                    nowElapsedMs = elapsedNowMs(),
                    timeoutMs = undoTimeoutMs,
                    wasPlaying = originSnapshot.isPlaying || request.cause == "context_rewind",
                )
                if (request.cause.startsWith("external_") || request.cause == "context_rewind") {
                    val actualPartIndex = current.book.parts.indexOfFirst { it.id == actual.partId }
                        .coerceAtLeast(0)
                    val originPartIndex = current.book.parts.indexOfFirst { it.id == origin.partId }
                        .coerceAtLeast(0)
                    val originWhole = origin.wholeBookMs
                        ?: current.book.wholeBookPosition(originPartIndex, origin.offsetMs)
                    val actualWhole = actual.wholeBookMs
                        ?: current.book.wholeBookPosition(actualPartIndex, actual.offsetMs)
                    runCatching {
                        onNavigationCompleted?.invoke(
                            PlaybackNavigationEvent(
                                bookId = current.book.id,
                                recordBookId = current.record.id,
                                cause = request.cause,
                                wholeBookPositionMs = actual.wholeBookMs
                                    ?: current.book.wholeBookPosition(actualPartIndex, actual.offsetMs),
                                partIndex = actualPartIndex,
                                partPositionMs = actual.offsetMs.coerceAtLeast(0L),
                                eventId = event.id,
                                wasPlaying = originSnapshot.isPlaying || request.cause == "context_rewind",
                                contextRewindMs = if (request.cause == "context_rewind") {
                                    (originWhole - actualWhole).coerceAtLeast(0L)
                                } else {
                                    request.contextRewindMs
                                },
                            ),
                        )
                    }
                }
            }
            event.copy(
                actual = actual,
                status = if (completed) {
                    com.omnitome.model.records.OperationStatus.COMPLETED
                } else {
                    // Ordinary transport must remain usable while recording reports degradation.
                    com.omnitome.model.records.OperationStatus.PENDING
                },
            )
        }
        val failure = result.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null && invalidateUndoOnFailure) undoPolicy.invalidate()
        return result
    }

    fun onPositionDiscontinuity(
        origin: RecordingPlayerSnapshot?,
        actual: RecordingPlayerSnapshot?,
        cause: String,
        dispatchGeneration: Long? = null,
    ) {
        val pending = inFlight.get()
        if (pending != null) {
            val callbackGeneration = dispatchGeneration
                ?: actual?.dispatchGeneration?.takeIf { it != 0L }
            val actualSnapshot = actual
            if (actualSnapshot != null && pending.matches(origin, actualSnapshot, callbackGeneration)) {
                pending.callback.complete(actualSnapshot)
            }
            return
        }
        if (origin == null || actual == null || origin == actual) return
        scope.launch { recordExternalDiscontinuity(origin, actual, cause) }
    }

    suspend fun stopAndFlush(
        snapshot: RecordingPlayerSnapshot? = null,
        clearPlayer: Boolean = true,
    ) = operations.withLock {
        undoPolicy.invalidate()
        val current = loaded
        val latest = snapshot ?: target.snapshot()
        if (current != null && latest != null && latest.belongsTo(current)) {
            coordinator.observe(latest.toObservation(current, stopped = true, reason = "stop"))
        }
        if (clearPlayer) target.stopAndClear()
        loaded = null
    }

    fun currentBook(): Book? = loaded?.book

    suspend fun currentPosition(): SavedPosition? {
        val current = loaded ?: return null
        val snapshot = target.snapshot() ?: return null
        return snapshot.takeIf { it.belongsTo(current) }?.toSavedPosition(current)
    }

    suspend fun rewindForContext(amountMs: Long): Long? {
        if (amountMs <= 0L) return null
        val current = loaded ?: return null
        val snapshot = target.snapshot()?.takeIf { it.belongsTo(current) } ?: return null
        val origin = snapshot.toSavedPosition(current)
        val partIndex = current.book.parts.indexOfFirst { it.id == origin.partId }
        if (partIndex < 0) return null
        val wholePosition = current.book.wholeBookPosition(partIndex, origin.offsetMs)
        val targetWhole = (wholePosition - amountMs).coerceAtLeast(0L)
        val targetPartIndex = if (current.book.totalDurationMs == BookMath.UNKNOWN_DURATION_MS) {
            partIndex
        } else {
            current.book.partIndexForPosition(targetWhole)
        }
        val targetOffset = if (targetPartIndex == partIndex &&
            current.book.parts.take(partIndex).any { it.durationMs == BookMath.UNKNOWN_DURATION_MS }
        ) {
            (origin.offsetMs - amountMs).coerceAtLeast(0L)
        } else {
            current.book.offsetInPart(targetWhole)
        }
        val result = seek(
            RecordingSeekRequest.absolute(
                operationId = UUID.randomUUID().toString(),
                mediaItemIndex = targetPartIndex,
                positionMs = targetOffset,
                cause = "context_rewind",
                contextRewindMs = (wholePosition - targetWhole).coerceAtLeast(0L),
            ),
        )
        val actual = result.getOrNull()?.actual ?: return null
        val actualIndex = current.book.parts.indexOfFirst { it.id == actual.partId }
        if (actualIndex < 0) return null
        return (wholePosition - current.book.wholeBookPosition(actualIndex, actual.offsetMs))
            .coerceAtLeast(0L)
    }

    suspend fun clearHistory(recordBookId: String) = operations.withLock {
        undoPolicy.invalidate()
        coordinator.clearHistory(recordBookId)
    }

    private suspend fun recordExternalDiscontinuity(
        originSnapshot: RecordingPlayerSnapshot,
        actualSnapshot: RecordingPlayerSnapshot,
        cause: String,
    ) = operations.withLock {
        try {
            val current = loaded ?: return@withLock
            if (!originSnapshot.belongsTo(current) || !actualSnapshot.belongsTo(current)) return@withLock
            val event = coordinator.prepareSeek(
                origin = originSnapshot.toSavedPosition(current),
                requested = actualSnapshot.toSavedPosition(current),
                reason = cause,
            )
            coordinator.observe(actualSnapshot.toObservation(current, reason = cause))
            val completed = coordinator.completeSeek(
                event.id,
                actualSnapshot.toSavedPosition(current),
                actualSnapshot.toProgress(current, clock.nowMs()),
            )
            if (completed) {
                undoPolicy.onSeek(
                    event = event.copy(
                        actual = actualSnapshot.toSavedPosition(current),
                        status = com.omnitome.model.records.OperationStatus.COMPLETED,
                    ),
                    cause = cause,
                    nowElapsedMs = elapsedNowMs(),
                    timeoutMs = undoTimeoutMs,
                    wasPlaying = originSnapshot.isPlaying,
                )
            } else {
                undoPolicy.invalidate()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            undoPolicy.invalidate()
        }
    }

    private fun elapsedNowMs(): Long = clock.elapsedMs()

    private data class LoadedRecordingBook(val book: Book, val record: RecordBook)

    private data class PendingCallback(
        val operationId: String,
        val catalogBookId: String,
        val expectedOrigin: RecordingPlayerSnapshot,
        val expectedDestination: RecordingPlayerSnapshot,
        @Volatile var dispatchGeneration: Long,
        val callback: CompletableDeferred<RecordingPlayerSnapshot>,
    ) {
        fun matches(
            origin: RecordingPlayerSnapshot?,
            actual: RecordingPlayerSnapshot?,
            callbackGeneration: Long?,
        ): Boolean {
            if (origin == null || actual == null) return false
            if (dispatchGeneration != 0L && callbackGeneration != dispatchGeneration) return false
            val originMatches = if (callbackGeneration != null) {
                origin.sameMediaItem(expectedOrigin)
            } else {
                origin.sameCoordinates(expectedOrigin)
            }
            return originMatches && actual.sameMediaItem(expectedDestination)
        }

        private fun RecordingPlayerSnapshot.sameCoordinates(other: RecordingPlayerSnapshot): Boolean =
            catalogBookId == other.catalogBookId &&
                partId == other.partId &&
                mediaItemIndex == other.mediaItemIndex &&
                offsetMs == other.offsetMs

        private fun RecordingPlayerSnapshot.sameMediaItem(other: RecordingPlayerSnapshot): Boolean =
            catalogBookId == other.catalogBookId &&
                partId == other.partId &&
                mediaItemIndex == other.mediaItemIndex
    }

    private fun RecordingPlayerSnapshot.belongsTo(loaded: LoadedRecordingBook): Boolean =
        catalogBookId == loaded.book.id &&
            mediaItemIndex in loaded.book.parts.indices &&
            loaded.book.parts[mediaItemIndex].id == partId

    private fun RecordingPlayerSnapshot.toSavedPosition(loaded: LoadedRecordingBook): SavedPosition {
        val precedingDurationsKnown = loaded.book.parts.take(mediaItemIndex)
            .none { it.durationMs == BookMath.UNKNOWN_DURATION_MS }
        return SavedPosition(
            recordBookId = loaded.record.id,
            partId = partId,
            offsetMs = offsetMs.coerceAtLeast(0L),
            wholeBookMs = loaded.book.wholeBookPosition(mediaItemIndex, offsetMs)
                .takeIf { precedingDurationsKnown },
            layoutRevision = loaded.record.layout.revision,
        )
    }

    private fun RecordingPlayerSnapshot.toObservation(
        loaded: LoadedRecordingBook,
        stopped: Boolean = false,
        reason: String? = null,
    ) = PlaybackObservation(
        position = toSavedPosition(loaded),
        isPlaying = isPlaying,
        playWhenReady = playWhenReady,
        buffering = buffering,
        ended = ended,
        stopped = stopped,
        reason = reason,
    )

    private fun RecordingPlayerSnapshot.toProgress(
        loaded: LoadedRecordingBook,
        nowMs: Long,
    ): PlaybackProgress {
        val wholeBookMs = toSavedPosition(loaded).wholeBookMs
            ?: loaded.book.wholeBookPosition(mediaItemIndex, offsetMs)
        return PlaybackProgress(
            bookId = loaded.book.id,
            positionMs = wholeBookMs,
            durationMs = loaded.book.totalDurationMs,
            isComplete = PlaybackPolicy.isComplete(loaded.book, wholeBookMs),
            updatedAtMs = nowMs,
            partIndex = mediaItemIndex,
            partPositionMs = offsetMs.coerceAtLeast(0L),
        )
    }
}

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

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (rebuildingPlaylist) return
            if (!playWhenReady) {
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

    suspend fun recordedSeek(request: RecordingSeekRequest): Result<HistoryEvent> {
        if (request.cause != "context_rewind") {
            breakStartedAtMs = null
            explicitPositionSelected = true
        }
        return navigation.seek(request)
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
        !PlaybackCommandPolicy.isPlaylistMutation(command) && super.isCommandAvailable(command)

    override fun getAvailableCommands(): Player.Commands =
        PlaybackCommandPolicy.withoutPlaylistMutation(super.getAvailableCommands())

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

    override fun seekBack() = enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.BACK, cause = "external_skip_back"),
    )

    override fun seekForward() = enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.FORWARD, cause = "external_skip_forward"),
    )

    override fun seekToPreviousMediaItem() = enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.PREVIOUS_MEDIA_ITEM, cause = "external_previous_part"),
    )

    override fun seekToPrevious() = enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.PREVIOUS, cause = "external_previous"),
    )

    override fun seekToNextMediaItem() = enqueue(
        RecordingSeekRequest(nextOperationId(), RecordingSeekKind.NEXT_MEDIA_ITEM, cause = "external_next_part"),
    )

    override fun seekToNext() = enqueue(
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
