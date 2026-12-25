package app.storywire.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.PlaybackProgress
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val DEFAULT_UNDO_TIMEOUT_MS = 8_000L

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

    suspend fun switchSource(bookId: String, replace: suspend () -> Boolean): Boolean = operations.withLock {
        if (loaded?.book?.id != bookId) false else replace()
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

    suspend fun seek(
        request: RecordingSeekRequest,
        canSeek: suspend () -> Boolean = { true },
    ): Result<HistoryEvent> = operations.withLock {
        // Recheck after earlier navigation has persisted its destination.
        if (!canSeek()) return@withLock Result.failure(IllegalStateException("Playback position changed"))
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
                        status = app.storywire.model.records.OperationStatus.COMPLETED,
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
                    app.storywire.model.records.OperationStatus.COMPLETED
                } else {
                    // Ordinary transport must remain usable while recording reports degradation.
                    app.storywire.model.records.OperationStatus.PENDING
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
        // Service teardown owns the player looper. An empty captured snapshot is final,
        // since querying that looper again would wait on our own shutdown.
        val latest = if (clearPlayer) snapshot ?: target.snapshot() else snapshot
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
                        status = app.storywire.model.records.OperationStatus.COMPLETED,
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
