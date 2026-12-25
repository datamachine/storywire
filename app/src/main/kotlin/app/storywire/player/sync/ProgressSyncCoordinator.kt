package app.storywire.player.sync

import app.storywire.data.local.ProgressSyncRepository
import app.storywire.data.remote.RemoteProgressSync
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.PlaybackProgress
import app.storywire.model.source.ProgressSyncDecision
import app.storywire.model.source.ProgressSyncPolicy
import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.playback.PlaybackNavigationEvent
import app.storywire.player.di.remoteConnectionErrorMessage
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Connection lookup seam kept small so sync policy and lifecycle stay testable off-device. */
interface ProgressSyncConnections {
    fun isProgressSyncEnabled(account: SourceAccount): Boolean
    suspend fun progressSyncFor(account: SourceAccount): RemoteProgressSync?
}

/** Playback seam for safely moving a loaded book without touching Room behind the player. */
interface ProgressSyncPlayback {
    fun currentBookId(): String?
    fun isActivelyPlaying(bookId: String): Boolean
    suspend fun moveToPositionPaused(
        bookId: String,
        positionMs: Long,
        cause: String,
        automatic: Boolean = false,
        expectedUpdatedAtMs: Long? = null,
    ): Result<Unit>
}

/**
 * Serializes per-book progress synchronization between the local-first Room store and an opt-in
 * self-hosted server. Connections are re-verified before every remote call and local write so a
 * disabled toggle or removed connection can never publish a late result.
 */
class ProgressSyncCoordinator(
    private val repository: ProgressSyncRepository,
    private val connections: ProgressSyncConnections,
    private val bookProvider: suspend (String) -> Book?,
    private val applyServerProgress: suspend (PlaybackProgress?, PlaybackProgress) -> Boolean,
    private val bookIdsForConnection: suspend (String) -> List<String>,
    private val playback: ProgressSyncPlayback,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val bookMutexes = ConcurrentHashMap<String, Mutex>()
    private val lastAttemptAtMs = ConcurrentHashMap<String, Long>()
    private val inFlightLock = Any()
    private val inFlightJobs = mutableMapOf<String, MutableSet<Job>>()

    suspend fun onNavigationCompleted(event: PlaybackNavigationEvent) {
        if (event.cause == "context_rewind" || event.cause == "server_sync") return
        onLocalProgressChanged(event.bookId, isTerminalOrPaused = !event.wasPlaying)
    }

    suspend fun onLocalProgressChanged(bookId: String, isTerminalOrPaused: Boolean) {
        val book = bookProvider(bookId) ?: return
        val ref = book.sourceRef ?: return
        if (!connections.isProgressSyncEnabled(ref.account)) return
        val progress = book.progress ?: return
        repository.markPendingPush(bookId, ref.account.connectionId, progress.updatedAtMs)
        val now = clock()
        if (!isTerminalOrPaused) {
            val last = lastAttemptAtMs[bookId]
            if (last != null && now - last < CHECKPOINT_THROTTLE_MS) return
        }
        lastAttemptAtMs[bookId] = now
        syncBook(bookId)
    }

    suspend fun syncBookIfEnabled(bookId: String) {
        val book = bookProvider(bookId) ?: return
        val ref = book.sourceRef ?: return
        if (!connections.isProgressSyncEnabled(ref.account)) return
        syncBook(bookId)
    }

    suspend fun syncBook(bookId: String) {
        mutexFor(bookId).withLock { syncBookLocked(bookId) }
    }

    suspend fun resolveConflictKeepLocal(bookId: String): Result<Unit> = mutexFor(bookId).withLock {
        val book = bookProvider(bookId)
            ?: return@withLock syncFailure("This book is no longer on this device")
        val ref = book.sourceRef ?: return@withLock syncFailure("This book is not from a remote server")
        if (!connections.isProgressSyncEnabled(ref.account)) {
            return@withLock syncFailure("Progress sync is off for this connection")
        }
        val state = repository.state(bookId)
        if (state?.conflict == null) return@withLock syncFailure("There is no server position conflict to resolve")
        val local = book.progress ?: return@withLock syncFailure("There is no local listening position to keep")
        val sync = connections.progressSyncFor(ref.account)
            ?: return@withLock syncFailure("This connection is not active")
        repository.clearConflict(bookId)
        repository.markPendingPush(bookId, ref.account.connectionId, local.updatedAtMs)
        val push = RemoteBookProgress(
            positionMs = local.positionMs,
            durationMs = knownDuration(book, local),
            isComplete = local.isComplete,
            updatedAtMs = local.updatedAtMs,
        )
        try {
            sync.pushProgress(ref, push)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val message = remoteConnectionErrorMessage(error)
            if (stillEligible(bookId, ref)) repository.recordError(bookId, message)
            return@withLock syncFailure(message)
        }
        if (!stillEligible(bookId, ref)) {
            return@withLock syncFailure("Progress sync changed before the position could be saved")
        }
        repository.recordSynced(
            bookId = bookId,
            connectionId = ref.account.connectionId,
            positionMs = local.positionMs,
            isComplete = local.isComplete,
            syncedAtMs = clock(),
            pushedLocalUpdatedAtMs = local.updatedAtMs,
        )
        Result.success(Unit)
    }

    suspend fun resolveConflictUseServer(bookId: String): Result<Unit> = mutexFor(bookId).withLock {
        val book = bookProvider(bookId)
            ?: return@withLock syncFailure("This book is no longer on this device")
        val ref = book.sourceRef ?: return@withLock syncFailure("This book is not from a remote server")
        if (!connections.isProgressSyncEnabled(ref.account)) {
            return@withLock syncFailure("Progress sync is off for this connection")
        }
        val state = repository.state(bookId)
        val conflict = state?.conflict ?: return@withLock syncFailure("There is no server position conflict to resolve")
        if (connections.progressSyncFor(ref.account) == null) {
            return@withLock syncFailure("This connection is not active")
        }
        val target = ProgressSyncPolicy.safeRemotePositionMs(conflict.remotePositionMs, book.totalDurationMs)
            ?: return@withLock syncFailure("This book's part lengths cannot safely map the server position")
        val pendingTimestamp = state.pendingLocalUpdatedAtMs
        if (playback.currentBookId() == bookId) {
            val result = playback.moveToPositionPaused(bookId, target, "server_sync")
            if (result.isFailure) {
                val message = "Playback could not move to the server position"
                if (stillEligible(bookId, ref)) repository.recordError(bookId, message)
                return@withLock syncFailure(message)
            }
            if (!stillEligible(bookId, ref)) {
                return@withLock syncFailure("Progress sync changed before the position could be applied")
            }
            repository.recordSynced(
                bookId = bookId,
                connectionId = ref.account.connectionId,
                positionMs = target,
                isComplete = conflict.remoteIsComplete,
                syncedAtMs = clock(),
                pushedLocalUpdatedAtMs = pendingTimestamp,
            )
        } else {
            val durations = book.parts.map { it.durationMs }
            val now = clock()
            val restored = PlaybackProgress(
                bookId = bookId,
                positionMs = target,
                durationMs = book.totalDurationMs,
                isComplete = conflict.remoteIsComplete,
                updatedAtMs = now,
                partIndex = BookMath.partIndexForPosition(durations, target),
                partPositionMs = BookMath.offsetInPart(durations, target),
            )
            if (!applyServerProgress(book.progress, restored)) {
                return@withLock syncFailure("Your position changed. Review the conflict again.")
            }
            if (!stillEligible(bookId, ref)) {
                return@withLock syncFailure("Progress sync changed before the position could be applied")
            }
            repository.recordSynced(
                bookId = bookId,
                connectionId = ref.account.connectionId,
                positionMs = target,
                isComplete = conflict.remoteIsComplete,
                syncedAtMs = now,
                pushedLocalUpdatedAtMs = pendingTimestamp,
            )
        }
        Result.success(Unit)
    }

    suspend fun flushPending(connectionId: String? = null) {
        val connectionIds = if (connectionId != null) {
            listOf(connectionId)
        } else {
            try {
                repository.pendingConnectionIds()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
        for (id in connectionIds) {
            val pending = try {
                repository.pendingForAccount(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            for (item in pending) {
                if (item.conflict != null) continue
                val book = try {
                    bookProvider(item.bookId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } ?: continue
                val ref = book.sourceRef ?: continue
                if (ref.account.connectionId != id) continue
                if (!connections.isProgressSyncEnabled(ref.account)) continue
                try {
                    syncBook(item.bookId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Transient failures leave the outbox row queued for the next reconnect.
                }
            }
        }
    }

    suspend fun onSyncDisabled(connectionId: String) {
        cancelInFlight(connectionId)
        repository.cancelForAccount(connectionId)
    }

    suspend fun deleteForConnection(connectionId: String) {
        cancelInFlight(connectionId)
        repository.deleteForAccount(connectionId)
    }

    suspend fun cancelInFlight(connectionId: String) {
        val jobs = synchronized(inFlightLock) { inFlightJobs.remove(connectionId)?.toList().orEmpty() }
        jobs.forEach { it.cancel(CancellationException("Progress sync was cancelled")) }
    }

    suspend fun syncConnection(connectionId: String) {
        val ids = try {
            bookIdsForConnection(connectionId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        for (bookId in ids) {
            try {
                syncBookIfEnabled(bookId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // One failed book must not block the rest of the connection's pull/check.
            }
        }
    }

    private suspend fun syncBookLocked(bookId: String) {
        val initialBook = bookProvider(bookId) ?: return
        val ref = initialBook.sourceRef ?: return
        trackInFlight(ref.account.connectionId) {
            syncBookWithRef(bookId, ref)
        }
    }

    private suspend fun syncBookWithRef(bookId: String, ref: SourceBookRef) {
        if (!connections.isProgressSyncEnabled(ref.account)) return
        val sync = connections.progressSyncFor(ref.account) ?: return
        val fetched = try {
            sync.fetchProgress(ref)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (stillEligible(bookId, ref)) repository.recordError(bookId, remoteConnectionErrorMessage(error))
            return
        }
        mergeProgress(bookId, ref, fetched, retryOnChange = true)
    }

    private suspend fun mergeProgress(
        bookId: String,
        ref: SourceBookRef,
        fetched: RemoteBookProgress?,
        retryOnChange: Boolean,
    ) {
        if (!stillEligible(bookId, ref)) return
        val book = bookProvider(bookId) ?: return
        if (book.sourceRef != ref) return
        val currentSync = connections.progressSyncFor(ref.account) ?: return
        val state = repository.state(bookId)
        val baseline = state?.baseline
        if (fetched == null && baseline != null && (baseline.positionMs > 0L || baseline.isComplete)) {
            repository.recordError(bookId, "Server position is unavailable. Retry to check again.")
            return
        }
        val remote = fetched ?: RemoteBookProgress(
            positionMs = 0L,
            durationMs = null,
            isComplete = false,
            updatedAtMs = 0L,
        )
        val activelyPlaying = playback.currentBookId() == bookId && playback.isActivelyPlaying(bookId)
        val local = book.progress
        val pendingAtMs = state?.pendingLocalUpdatedAtMs
        if (state?.pendingPush == true && local != null && pendingAtMs != null && pendingAtMs < local.updatedAtMs) {
            repository.markPendingPush(bookId, ref.account.connectionId, local.updatedAtMs)
        }
        val decision = ProgressSyncPolicy.evaluate(
            local = local,
            remote = remote,
            baseline = state?.baseline,
            totalDurationMs = book.totalDurationMs,
            bookIsActivelyPlaying = activelyPlaying,
        )
        when (decision) {
            ProgressSyncDecision.InSync -> {
                repository.recordSynced(
                    bookId = bookId,
                    connectionId = ref.account.connectionId,
                    positionMs = local?.positionMs ?: remote.positionMs,
                    isComplete = local?.isComplete ?: remote.isComplete,
                    syncedAtMs = clock(),
                    pushedLocalUpdatedAtMs = local?.updatedAtMs,
                )
            }
            ProgressSyncDecision.PushLocal -> {
                val progress = local ?: run {
                    repository.clearPending(bookId)
                    return
                }
                if (!stillEligible(bookId, ref)) return
                val push = RemoteBookProgress(
                    positionMs = progress.positionMs,
                    durationMs = knownDuration(book, progress),
                    isComplete = progress.isComplete,
                    updatedAtMs = progress.updatedAtMs,
                )
                try {
                    currentSync.pushProgress(ref, push)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (stillEligible(bookId, ref)) repository.recordError(bookId, remoteConnectionErrorMessage(error))
                    return
                }
                if (!stillEligible(bookId, ref)) return
                repository.recordSynced(
                    bookId = bookId,
                    connectionId = ref.account.connectionId,
                    positionMs = progress.positionMs,
                    isComplete = progress.isComplete,
                    syncedAtMs = clock(),
                    pushedLocalUpdatedAtMs = progress.updatedAtMs,
                )
            }
            is ProgressSyncDecision.ApplyRemote -> {
                if (!stillEligible(bookId, ref)) return
                val latestBook = bookProvider(bookId) ?: return
                if (latestBook.sourceRef != ref) return
                if (latestBook.progress != local) {
                    if (retryOnChange) mergeProgress(bookId, ref, fetched, retryOnChange = false)
                    return
                }
                val pendingTimestamp = local?.updatedAtMs
                if (playback.currentBookId() == bookId) {
                    if (playback.isActivelyPlaying(bookId)) {
                        repository.recordConflict(
                            bookId = bookId,
                            connectionId = ref.account.connectionId,
                            remotePositionMs = decision.positionMs,
                            remoteIsComplete = decision.isComplete,
                            remoteUpdatedAtMs = decision.remoteUpdatedAtMs,
                        )
                        return
                    }
                    val moved = playback.moveToPositionPaused(
                        bookId,
                        decision.positionMs,
                        "server_sync",
                        automatic = true,
                        expectedUpdatedAtMs = local?.updatedAtMs,
                    )
                    if (moved.isFailure) {
                        val message = "Playback could not move to the server position"
                        if (stillEligible(bookId, ref)) repository.recordError(bookId, message)
                        return
                    }
                    if (!stillEligible(bookId, ref)) return
                    repository.recordSynced(
                        bookId = bookId,
                        connectionId = ref.account.connectionId,
                        positionMs = decision.positionMs,
                        isComplete = decision.isComplete,
                        syncedAtMs = clock(),
                        pushedLocalUpdatedAtMs = pendingTimestamp,
                    )
                } else {
                    val target = ProgressSyncPolicy.safeRemotePositionMs(decision.positionMs, latestBook.totalDurationMs)
                    if (target == null) {
                        repository.clearConflict(bookId)
                        repository.clearPending(bookId)
                        return
                    }
                    val durations = latestBook.parts.map { it.durationMs }
                    val now = clock()
                    val restored = PlaybackProgress(
                        bookId = bookId,
                        positionMs = target,
                        durationMs = latestBook.totalDurationMs,
                        isComplete = decision.isComplete,
                        updatedAtMs = now,
                        partIndex = BookMath.partIndexForPosition(durations, target),
                        partPositionMs = BookMath.offsetInPart(durations, target),
                    )
                    if (!applyServerProgress(local, restored)) {
                        if (retryOnChange) mergeProgress(bookId, ref, fetched, retryOnChange = false)
                        return
                    }
                    if (!stillEligible(bookId, ref)) return
                    repository.recordSynced(
                        bookId = bookId,
                        connectionId = ref.account.connectionId,
                        positionMs = target,
                        isComplete = decision.isComplete,
                        syncedAtMs = now,
                        pushedLocalUpdatedAtMs = pendingTimestamp,
                    )
                }
            }
            is ProgressSyncDecision.Conflict -> {
                if (!stillEligible(bookId, ref)) return
                repository.recordConflict(
                    bookId = bookId,
                    connectionId = ref.account.connectionId,
                    remotePositionMs = decision.conflict.remotePositionMs,
                    remoteIsComplete = decision.conflict.remoteIsComplete,
                    remoteUpdatedAtMs = decision.conflict.remoteUpdatedAtMs,
                )
            }
            is ProgressSyncDecision.Unsupported -> {
                if (!stillEligible(bookId, ref)) return
                repository.clearConflict(bookId)
                repository.clearPending(bookId)
            }
        }
    }

    private suspend fun <T> trackInFlight(connectionId: String, block: suspend () -> T): T {
        val job = currentCoroutineContext()[Job]
        if (job != null) {
            synchronized(inFlightLock) {
                inFlightJobs.getOrPut(connectionId) { mutableSetOf() }.add(job)
            }
        }
        return try {
            block()
        } finally {
            if (job != null) {
                synchronized(inFlightLock) {
                    inFlightJobs[connectionId]?.remove(job)
                }
            }
        }
    }

    private suspend fun stillEligible(bookId: String, ref: SourceBookRef): Boolean {
        if (!connections.isProgressSyncEnabled(ref.account)) return false
        if (connections.progressSyncFor(ref.account) == null) return false
        val current = try {
            bookProvider(bookId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return current?.sourceRef == ref
    }

    private fun knownDuration(book: Book, progress: PlaybackProgress): Long? =
        book.totalDurationMs.takeIf { it > 0L && it != BookMath.UNKNOWN_DURATION_MS }
            ?: progress.durationMs.takeIf { it > 0L && it != BookMath.UNKNOWN_DURATION_MS }

    private fun mutexFor(bookId: String): Mutex = bookMutexes.computeIfAbsent(bookId) { Mutex() }

    private fun syncFailure(message: String): Result<Unit> = Result.failure(IllegalStateException(message))

    private companion object {
        const val CHECKPOINT_THROTTLE_MS = 45_000L
    }
}
