package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.PlaybackProgress
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import app.storywire.model.records.SavedPosition
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * Serializes observed transport changes and two-phase navigation writes.
 *
 * The actor only waits for bounded persistence work. Player dispatch and its eventual callback
 * happen outside this queue, so a pending seek can never deadlock its own completion command.
 */
class RecordingCoordinator(
    private val repository: RecordsRepository,
    private val clock: RecordingClock = SystemRecordingClock,
    private val idSupplier: () -> String = { UUID.randomUUID().toString() },
    scope: CoroutineScope,
) {
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val _recordingDegraded = MutableStateFlow(false)
    val recordingDegraded: StateFlow<Boolean> = _recordingDegraded.asStateFlow()

    private var loaded: LoadedBook? = null
    private var activeSession: ActiveSession? = null
    private var transport = Transport.UNKNOWN
    private var lastObservation: PlaybackObservation? = null
    private val pendingSeeks = linkedMapOf<String, PendingSeek>()
    private var operationEpoch = 0L

    init {
        scope.launch {
            while (isActive) {
                delay(CHECKPOINT_INTERVAL_MS)
                commands.send(Command.CadenceTick)
            }
        }
        scope.launch {
            retryUnit { repository.interruptOpenSessions(clock.nowMs()) }
            for (command in commands) {
                try {
                    when (command) {
                        is Command.Load -> command.result.complete(handleLoad(command.book))
                        is Command.PrepareLoad ->
                            command.result.complete(retryValue { repository.attach(command.book) })
                        is Command.CommitLoad -> command.result.complete(
                            handleCommittedLoad(command.book, command.record, command.outgoing),
                        )
                        is Command.Observe -> {
                            handleObservation(command.observation)
                            command.result.complete(Unit)
                        }
                        is Command.Checkpoint -> {
                            handleCheckpoint(command.position)
                            command.result.complete(Unit)
                        }
                        Command.CadenceTick -> {
                            val observation = lastObservation
                            if (observation != null && transport == Transport.PLAYING) {
                                handleCheckpoint(observation.position)
                            }
                        }
                        is Command.PrepareSeek -> command.result.complete(handlePrepareSeek(command))
                        is Command.CompleteSeek -> command.result.complete(handleCompleteSeek(command))
                        is Command.FailSeek -> {
                            handleFailSeek(command)
                            command.result.complete(Unit)
                        }
                        is Command.ClearHistory -> {
                            handleClearHistory(command.recordBookId)
                            command.result.complete(Unit)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    command.fail(cancelled)
                    throw cancelled
                } catch (error: Throwable) {
                    command.fail(error)
                }
            }
        }
    }

    suspend fun load(book: Book): RecordBook = submit(Command.Load(book))

    /** Attaches a record book without publishing it as the current coordinator identity. */
    suspend fun prepareLoad(book: Book): RecordBook = submit(Command.PrepareLoad(book))

    /** Publishes a previously prepared record after the player has accepted its playlist. */
    suspend fun commitLoad(
        book: Book,
        record: RecordBook,
        outgoing: PlaybackObservation? = null,
    ): RecordBook = submit(Command.CommitLoad(book, record, outgoing))

    suspend fun observe(observation: PlaybackObservation) {
        submit(Command.Observe(observation))
    }

    suspend fun checkpoint(position: SavedPosition) {
        submit(Command.Checkpoint(position))
    }

    suspend fun prepareSeek(
        origin: SavedPosition,
        requested: SavedPosition,
        reason: String,
        relatedEventId: String? = null,
        recovery: Boolean = false,
        operationId: String? = null,
    ): HistoryEvent = submit(
        Command.PrepareSeek(origin, requested, reason, relatedEventId, recovery, operationId),
    )

    suspend fun completeSeek(id: String, actual: SavedPosition, progress: PlaybackProgress): Boolean =
        submit(Command.CompleteSeek(id, actual, progress))

    suspend fun failSeek(id: String, reason: String) {
        submit(Command.FailSeek(id, reason))
    }

    suspend fun clearHistory(recordBookId: String) {
        submit(Command.ClearHistory(recordBookId))
    }

    private suspend fun handleLoad(book: Book): RecordBook {
        return handleLoad(book, retryValue { repository.attach(book) })
    }

    private suspend fun handleCommittedLoad(
        book: Book,
        attached: RecordBook,
        outgoing: PlaybackObservation?,
    ): RecordBook {
        if (outgoing != null) handleObservation(outgoing)
        return handleLoad(book, attached)
    }

    private suspend fun handleLoad(book: Book, attached: RecordBook): RecordBook {
        val previous = loaded
        if (previous != null && previous.record.id != attached.id) {
            closeForReplacement()
            transport = Transport.UNKNOWN
            lastObservation = null
        }
        loaded = LoadedBook(book, attached)
        return attached
    }

    private suspend fun closeForReplacement() {
        val session = activeSession
        if (session == null) {
            supersedePending("book_replaced")
            return
        }
        val position = lastObservation?.position
        if (!session.session.navigationOnly && position != null) {
            appendLifecycle(EventKind.STOP, position, "book_replaced")
        }
        endActiveSession(interrupted = false)
    }

    private suspend fun handleObservation(observation: PlaybackObservation) {
        requireLoadedPosition(observation.position)
        lastObservation = observation

        when {
            observation.ended -> finishTransport(EventKind.COMPLETE, observation)
            observation.stopped -> finishTransport(EventKind.STOP, observation)
            observation.isPlaying -> observePlaying(observation)
            observation.buffering -> Unit
            else -> observeNotPlaying(observation)
        }
    }

    private suspend fun observePlaying(observation: PlaybackObservation) {
        val session = activeSession
        if (session == null || session.session.navigationOnly) {
            if (session != null) endActiveSession(interrupted = false, invalidatePending = false)
            val started = beginSession(navigationOnly = false) ?: run {
                transport = Transport.PLAYING
                return
            }
            activeSession = started
            appendLifecycle(EventKind.START, observation.position, observation.reason)
            started.lastCheckpointElapsedMs = clock.elapsedMs()
            started.lastCheckpointPosition = observation.position
        } else if (transport != Transport.PLAYING) {
            appendLifecycle(EventKind.RESUME, observation.position, observation.reason)
            session.lastCheckpointElapsedMs = clock.elapsedMs()
            session.lastCheckpointPosition = observation.position
        }
        transport = Transport.PLAYING
    }

    private suspend fun observeNotPlaying(observation: PlaybackObservation) {
        if (transport != Transport.PLAYING) {
            transport = Transport.PAUSED
            return
        }
        val session = activeSession
        if (session != null && !session.session.navigationOnly) {
            val reason = observation.reason ?: if (observation.playWhenReady) "interruption" else null
            appendLifecycle(EventKind.PAUSE, observation.position, reason)
        }
        transport = Transport.PAUSED
    }

    private suspend fun finishTransport(kind: EventKind, observation: PlaybackObservation) {
        val session = activeSession
        if (session != null && !session.session.navigationOnly) {
            appendLifecycle(kind, observation.position, observation.reason)
        }
        if (session != null) {
            endActiveSession(interrupted = false)
        } else {
            supersedePending("session_ended")
        }
        transport = Transport.PAUSED
    }

    private suspend fun handleCheckpoint(position: SavedPosition) {
        requireLoadedPosition(position)
        val session = activeSession ?: return
        if (transport != Transport.PLAYING || session.session.navigationOnly) return
        if (position == session.lastCheckpointPosition) return

        val elapsed = clock.elapsedMs()
        val sinceLast = elapsed - session.lastCheckpointElapsedMs
        if (sinceLast < CHECKPOINT_INTERVAL_MS || sinceLast < 0L) return

        val event = event(
            session = session,
            kind = EventKind.CHECKPOINT,
            origin = position,
            actual = position,
            status = OperationStatus.COMPLETED,
            reason = null,
        )
        if (append(event, session.generation, progressFor(position))) {
            session.lastCheckpointElapsedMs = elapsed
            session.lastCheckpointPosition = position
        }
    }

    private suspend fun handlePrepareSeek(command: Command.PrepareSeek): HistoryEvent {
        requireLoadedPosition(command.origin)
        requireLoadedPosition(command.requested)
        // A newer navigation supersedes callbacks for every older operation.
        supersedePending("superseded_by_newer_seek")
        val epoch = operationEpoch
        var session = activeSession
        if (session == null) {
            session = beginSession(navigationOnly = true)
            if (session != null) activeSession = session
        }

        val event = if (session != null) {
            event(
                session = session,
                kind = if (command.recovery) EventKind.RECOVERY else EventKind.SEEK,
                origin = command.origin,
                requested = command.requested,
                actual = null,
                status = OperationStatus.PENDING,
                reason = command.reason,
                relatedEventId = command.relatedEventId,
                id = command.operationId,
            )
        } else {
            HistoryEvent(
                id = command.operationId ?: idSupplier(),
                sessionId = idSupplier(),
                sequence = 1L,
                atMs = clock.nowMs(),
                kind = if (command.recovery) EventKind.RECOVERY else EventKind.SEEK,
                origin = command.origin,
                requested = command.requested,
                actual = null,
                status = OperationStatus.PENDING,
                reason = command.reason,
                relatedEventId = command.relatedEventId,
            )
        }

        val durable = session != null && append(event, session.generation, null)
        if (command.recovery && !durable) {
            throw IOException("Unable to preserve recovery origin")
        }
        pendingSeeks[event.id] = PendingSeek(event, session?.generation, epoch, durable)
        return event
    }

    private suspend fun handleCompleteSeek(command: Command.CompleteSeek): Boolean {
        val pending = pendingSeeks[command.id] ?: return false
        if (pending.epoch != operationEpoch) return false
        requireLoadedPosition(command.actual)
        if (lastObservation?.position != command.actual || !progressMatches(command.actual, command.progress)) return false
        val generation = pending.generation ?: return false

        if (!pending.durable && !append(pending.event, generation, null)) return false
        pending.durable = true
        val completed = pending.event.copy(
            actual = command.actual,
            status = OperationStatus.COMPLETED,
        )
        if (finish(completed, generation, command.progress)) {
            pendingSeeks.remove(command.id)
            operationEpoch++
            lastObservation = lastObservation?.copy(position = command.actual)
            return true
        }
        return false
    }

    private suspend fun handleFailSeek(command: Command.FailSeek) {
        val pending = pendingSeeks[command.id] ?: return
        if (pending.epoch != operationEpoch) return
        val generation = pending.generation ?: return
        if (!pending.durable && !append(pending.event, generation, null)) return
        pending.durable = true
        val failed = pending.event.copy(
            actual = null,
            status = OperationStatus.FAILED,
            reason = command.reason,
        )
        if (finish(failed, generation, null)) pendingSeeks.remove(command.id)
    }

    private suspend fun handleClearHistory(recordBookId: String) {
        val newGeneration = retryValue { repository.clearHistory(recordBookId) }
        pendingSeeks.clear()
        operationEpoch++
        val current = loaded
        if (current?.record?.id != recordBookId) return

        activeSession = null
        val observation = lastObservation
        if (transport == Transport.PLAYING && observation != null) {
            val session = beginSession(navigationOnly = false, knownGeneration = newGeneration)
                ?: return
            activeSession = session
            appendLifecycle(EventKind.START, observation.position, "history_cleared")
            session.lastCheckpointElapsedMs = clock.elapsedMs()
            session.lastCheckpointPosition = observation.position
        }
    }

    private suspend fun beginSession(
        navigationOnly: Boolean,
        knownGeneration: Long? = null,
    ): ActiveSession? {
        val record = requireNotNull(loaded).record
        val session = HistorySession(
            id = idSupplier(),
            recordBookId = record.id,
            startedAtMs = clock.nowMs(),
            endedAtMs = null,
            interrupted = false,
            navigationOnly = navigationOnly,
        )
        val generation = if (knownGeneration == null) {
            retryValueOrNull { repository.beginSession(session) }
        } else {
            val persisted = retryUnitResult { repository.beginSession(session) }
            if (persisted) knownGeneration else null
        }
        return generation?.let { ActiveSession(session, it) }
    }

    private suspend fun appendLifecycle(kind: EventKind, position: SavedPosition, reason: String?) {
        val session = activeSession ?: return
        val event = event(
            session = session,
            kind = kind,
            origin = position,
            actual = position,
            status = OperationStatus.COMPLETED,
            reason = reason,
        )
        append(event, session.generation, progressFor(position))
    }

    private fun event(
        session: ActiveSession,
        kind: EventKind,
        origin: SavedPosition,
        requested: SavedPosition? = null,
        actual: SavedPosition?,
        status: OperationStatus,
        reason: String?,
        relatedEventId: String? = null,
        id: String? = null,
    ): HistoryEvent = HistoryEvent(
        id = id ?: idSupplier(),
        sessionId = session.session.id,
        sequence = session.nextSequence++,
        atMs = clock.nowMs(),
        kind = kind,
        origin = origin,
        requested = requested,
        actual = actual,
        status = status,
        reason = reason,
        relatedEventId = relatedEventId,
    )

    private suspend fun append(
        event: HistoryEvent,
        generation: Long,
        progress: PlaybackProgress?,
    ): Boolean = retryBoolean { repository.append(event, generation, progress) }

    private suspend fun finish(
        event: HistoryEvent,
        generation: Long,
        progress: PlaybackProgress?,
    ): Boolean = retryBoolean { repository.finish(event, generation, progress) }

    private suspend fun endActiveSession(interrupted: Boolean, invalidatePending: Boolean = true) {
        val session = activeSession
        if (session == null) {
            if (invalidatePending) supersedePending("session_ended")
            return
        }
        retryUnit { repository.endSession(session.session.id, clock.nowMs(), interrupted) }
        if (invalidatePending) {
            supersedePending("session_ended")
        }
        activeSession = null
    }

    private suspend fun supersedePending(reason: String) {
        val pending = pendingSeeks.values.toList()
        pendingSeeks.clear()
        operationEpoch++
        for (intent in pending) {
            val generation = intent.generation ?: continue
            if (!intent.durable) continue
            finish(
                intent.event.copy(status = OperationStatus.FAILED, reason = reason),
                generation,
                null,
            )
        }
    }

    private fun progressMatches(actual: SavedPosition, progress: PlaybackProgress): Boolean {
        val book = loaded?.book ?: return false
        if (progress.bookId != book.id) return false
        if (actual.wholeBookMs != null && progress.positionMs != actual.wholeBookMs) return false
        val partIndex = book.parts.indexOfFirst { it.id == actual.partId }
        if (progress.partIndex != null && progress.partIndex != partIndex) return false
        if (progress.partPositionMs != null && progress.partPositionMs != actual.offsetMs) return false
        return true
    }

    private fun progressFor(position: SavedPosition): PlaybackProgress {
        val book = requireNotNull(loaded).book
        val partIndex = book.parts.indexOfFirst { it.id == position.partId }
        require(partIndex >= 0) { "Position uses an unknown part" }
        val wholeBookMs = position.wholeBookMs
            ?: book.wholeBookPosition(partIndex, position.offsetMs)
        return PlaybackProgress(
            bookId = book.id,
            positionMs = wholeBookMs,
            durationMs = book.totalDurationMs,
            isComplete = PlaybackPolicy.isComplete(book, wholeBookMs),
            updatedAtMs = clock.nowMs(),
            partIndex = partIndex,
            partPositionMs = position.offsetMs,
        )
    }

    private fun requireLoadedPosition(position: SavedPosition) {
        val record = requireNotNull(loaded) { "No book is loaded" }.record
        require(position.recordBookId == record.id) { "Position belongs to another book" }
        require(position.layoutRevision == record.layout.revision) { "Position uses another layout" }
        require(record.layout.parts.any { it.id == position.partId }) { "Position uses an unknown part" }
    }

    private suspend fun retryBoolean(write: suspend () -> Boolean): Boolean {
        repeat(RETRY_DELAYS_MS.size + 1) { attempt ->
            try {
                if (write()) {
                    _recordingDegraded.value = false
                    return true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // The warning remains active until a later durable write succeeds.
            }
            _recordingDegraded.value = true
            if (attempt < RETRY_DELAYS_MS.size) delay(RETRY_DELAYS_MS[attempt])
        }
        return false
    }

    private suspend fun retryUnit(write: suspend () -> Unit) {
        retryUnitResult(write)
    }

    private suspend fun retryUnitResult(write: suspend () -> Unit): Boolean {
        repeat(RETRY_DELAYS_MS.size + 1) { attempt ->
            try {
                write()
                _recordingDegraded.value = false
                return true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                _recordingDegraded.value = true
                if (attempt < RETRY_DELAYS_MS.size) delay(RETRY_DELAYS_MS[attempt])
            }
        }
        return false
    }

    private suspend fun <T> retryValue(write: suspend () -> T): T {
        var failure: Throwable? = null
        repeat(RETRY_DELAYS_MS.size + 1) { attempt ->
            try {
                return write().also { _recordingDegraded.value = false }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                failure = error
                _recordingDegraded.value = true
                if (attempt < RETRY_DELAYS_MS.size) delay(RETRY_DELAYS_MS[attempt])
            }
        }
        throw requireNotNull(failure)
    }

    private suspend fun <T> retryValueOrNull(write: suspend () -> T): T? =
        try {
            retryValue(write)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

    private suspend fun <T> submit(command: Command.WithResult<T>): T {
        commands.send(command)
        return command.result.await()
    }

    private data class LoadedBook(val book: Book, val record: RecordBook)

    private data class ActiveSession(
        val session: HistorySession,
        val generation: Long,
        var nextSequence: Long = 1L,
        var lastCheckpointElapsedMs: Long = 0L,
        var lastCheckpointPosition: SavedPosition? = null,
    )

    private data class PendingSeek(
        val event: HistoryEvent,
        val generation: Long?,
        val epoch: Long,
        var durable: Boolean,
    )

    private enum class Transport { UNKNOWN, PLAYING, PAUSED }

    private sealed interface Command {
        sealed interface WithResult<T> : Command {
            val result: CompletableDeferred<T>
        }

        data class Load(
            val book: Book,
            override val result: CompletableDeferred<RecordBook> = CompletableDeferred(),
        ) : WithResult<RecordBook>
        data class PrepareLoad(
            val book: Book,
            override val result: CompletableDeferred<RecordBook> = CompletableDeferred(),
        ) : WithResult<RecordBook>
        data class CommitLoad(
            val book: Book,
            val record: RecordBook,
            val outgoing: PlaybackObservation?,
            override val result: CompletableDeferred<RecordBook> = CompletableDeferred(),
        ) : WithResult<RecordBook>
        data class Observe(
            val observation: PlaybackObservation,
            override val result: CompletableDeferred<Unit> = CompletableDeferred(),
        ) : WithResult<Unit>
        data class Checkpoint(
            val position: SavedPosition,
            override val result: CompletableDeferred<Unit> = CompletableDeferred(),
        ) : WithResult<Unit>
        data class PrepareSeek(
            val origin: SavedPosition,
            val requested: SavedPosition,
            val reason: String,
            val relatedEventId: String?,
            val recovery: Boolean,
            val operationId: String?,
            override val result: CompletableDeferred<HistoryEvent> = CompletableDeferred(),
        ) : WithResult<HistoryEvent>
        data class CompleteSeek(
            val id: String,
            val actual: SavedPosition,
            val progress: PlaybackProgress,
            override val result: CompletableDeferred<Boolean> = CompletableDeferred(),
        ) : WithResult<Boolean>
        data class FailSeek(
            val id: String,
            val reason: String,
            override val result: CompletableDeferred<Unit> = CompletableDeferred(),
        ) : WithResult<Unit>
        data class ClearHistory(
            val recordBookId: String,
            override val result: CompletableDeferred<Unit> = CompletableDeferred(),
        ) : WithResult<Unit>

        data object CadenceTick : Command

        fun fail(error: Throwable) {
            when (this) {
                is Load -> result.completeExceptionally(error)
                is PrepareLoad -> result.completeExceptionally(error)
                is CommitLoad -> result.completeExceptionally(error)
                is Observe -> result.completeExceptionally(error)
                is Checkpoint -> result.completeExceptionally(error)
                is PrepareSeek -> result.completeExceptionally(error)
                is CompleteSeek -> result.completeExceptionally(error)
                is FailSeek -> result.completeExceptionally(error)
                is ClearHistory -> result.completeExceptionally(error)
                CadenceTick -> Unit
            }
        }
    }

    private companion object {
        const val CHECKPOINT_INTERVAL_MS = 10_000L
        val RETRY_DELAYS_MS = longArrayOf(100L, 300L, 1_000L)
    }
}
