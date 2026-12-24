package app.storywire.player.ui.remote

import app.storywire.data.local.RemoteLibraryIndex
import app.storywire.model.source.RemoteLibraryKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class RefreshReport(
    val succeeded: Set<RemoteLibraryKey> = emptySet(),
    val failures: Map<RemoteLibraryKey, Throwable> = emptyMap(),
    val skipped: Set<RemoteLibraryKey> = emptySet(),
)

sealed interface RemoteLibrarySyncStatus {
    data object Idle : RemoteLibrarySyncStatus
    data object Refreshing : RemoteLibrarySyncStatus
    data class Failed(val error: Throwable) : RemoteLibrarySyncStatus
    data class Succeeded(val syncedAtMs: Long) : RemoteLibrarySyncStatus
}

/**
 * Owns the process-wide refresh budget and per-library lifetime.  A refresh remains shared while
 * any caller waits for it; lifecycle invalidation advances a generation and serializes with its
 * final Room replacement.
 */
class RemoteLibrarySyncCoordinator(
    private val index: RemoteLibraryIndex,
    private val syncer: RemoteLibraryIndexSyncer,
    private val isRefreshAllowed: suspend (RemoteLibraryKey) -> Boolean = { true },
    private val maxConcurrentLibraries: Int = DEFAULT_MAX_CONCURRENT_LIBRARIES,
    private val workerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val mutex = Mutex()
    private val budget = Semaphore(maxConcurrentLibraries)
    private val inFlight = mutableMapOf<RemoteLibraryKey, kotlinx.coroutines.Deferred<RefreshReport>>()
    private val generations = mutableMapOf<RemoteLibraryKey, Long>()
    private val publicationGates = mutableMapOf<RemoteLibraryKey, Mutex>()
    private val retiredAccounts = mutableSetOf<String>()
    private val retiredLibraries = mutableSetOf<RemoteLibraryKey>()
    private val _statuses = MutableStateFlow<Map<RemoteLibraryKey, RemoteLibrarySyncStatus>>(emptyMap())
    val statuses: StateFlow<Map<RemoteLibraryKey, RemoteLibrarySyncStatus>> = _statuses.asStateFlow()

    suspend fun refresh(keys: Set<RemoteLibraryKey>, force: Boolean): Result<RefreshReport> = try {
        val reports = coroutineScope { keys.map { refreshShared(it, force) }.awaitAll() }
        Result.success(reports.fold(RefreshReport()) { report, next -> report.merge(next) })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    /** Prevents an already-fetched response from replacing rows after disable/removal. */
    suspend fun invalidate(key: RemoteLibraryKey) {
        val gate = mutex.withLock {
            retiredLibraries += key
            generations[key] = (generations[key] ?: 0L) + 1L
            inFlight.remove(key)?.cancel()
            _statuses.value = _statuses.value + (key to RemoteLibrarySyncStatus.Idle)
            publicationGates.getOrPut(key, ::Mutex)
        }
        // Wait for any publish that began before the generation changed to leave its critical area.
        gate.withLock { }
    }

    suspend fun invalidate(connectionId: String) {
        val gates = mutex.withLock {
            retiredAccounts += connectionId
            (inFlight.keys + generations.keys + publicationGates.keys).filter { it.account.connectionId == connectionId }.toSet()
                .onEach { key ->
                    generations[key] = (generations[key] ?: 0L) + 1L
                    inFlight.remove(key)?.cancel()
                    _statuses.value = _statuses.value + (key to RemoteLibrarySyncStatus.Idle)
                }
                .map { key -> publicationGates.getOrPut(key, ::Mutex) }
        }
        gates.forEach { gate -> gate.withLock { } }
    }

    suspend fun allowAccount(connectionId: String) = mutex.withLock {
        retiredAccounts -= connectionId
        retiredLibraries.removeAll { it.account.connectionId == connectionId }
    }

    suspend fun allowLibrary(key: RemoteLibraryKey) = mutex.withLock { retiredLibraries -= key }

    private suspend fun refreshShared(key: RemoteLibraryKey, force: Boolean) = mutex.withLock {
        if (isRetiredLocked(key)) CompletableDeferred(RefreshReport(skipped = setOf(key))) else inFlight[key] ?: run {
            lateinit var created: kotlinx.coroutines.Deferred<RefreshReport>
            created = workerScope.async(start = CoroutineStart.LAZY) {
            try {
                refreshOne(key, force, generationFor(key))
            } finally {
                    mutex.withLock { if (inFlight[key] === created) inFlight.remove(key) }
            }
            }
            inFlight[key] = created
            created.start()
            created
        }
    }

    private suspend fun generationFor(key: RemoteLibraryKey): Long = mutex.withLock { generations[key] ?: 0L }

    private suspend fun refreshOne(key: RemoteLibraryKey, force: Boolean, generation: Long): RefreshReport {
        if (!isCurrentAndAllowed(key, generation)) return RefreshReport(skipped = setOf(key))
        val lastSuccess = try {
            index.lastSuccessAtMs(key.account, key.libraryId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            updateStatus(key, RemoteLibrarySyncStatus.Failed(error))
            return RefreshReport(failures = mapOf(key to error))
        }
        if (!force && !syncer.isStale(lastSuccess)) return RefreshReport(skipped = setOf(key))
        updateStatus(key, RemoteLibrarySyncStatus.Refreshing)
        return try {
            val outcome = budget.withPermit {
                syncer.sync(
                    key.account,
                    key.libraryId,
                    canPublish = { isCurrentAndAllowed(key, generation) },
                    publish = { books, syncedAtMs -> publishIfCurrent(key, generation, books, syncedAtMs) },
                ).getOrThrow()
            }
            updateStatus(key, RemoteLibrarySyncStatus.Succeeded(outcome.syncedAtMs))
            RefreshReport(succeeded = setOf(key))
        } catch (_: IndexPublicationInvalidatedException) {
            updateStatus(key, RemoteLibrarySyncStatus.Idle)
            RefreshReport(skipped = setOf(key))
        } catch (cancelled: CancellationException) {
            updateStatus(key, RemoteLibrarySyncStatus.Idle)
            throw cancelled
        } catch (error: Throwable) {
            updateStatus(key, RemoteLibrarySyncStatus.Failed(error))
            RefreshReport(failures = mapOf(key to error))
        }
    }

    private suspend fun publishIfCurrent(
        key: RemoteLibraryKey,
        generation: Long,
        books: List<app.storywire.model.source.SourceBookSummary>,
        syncedAtMs: Long,
    ): Boolean = gateFor(key).withLock {
        if (!isCurrentAndAllowed(key, generation)) return@withLock false
        index.replaceLibrary(key.account, key.libraryId, books, syncedAtMs)
        true
    }

    private suspend fun isCurrentAndAllowed(key: RemoteLibraryKey, generation: Long): Boolean =
        mutex.withLock { !isRetiredLocked(key) && (generations[key] ?: 0L) == generation } && isRefreshAllowed(key)

    private fun isRetiredLocked(key: RemoteLibraryKey): Boolean =
        key.account.connectionId in retiredAccounts || key in retiredLibraries

    private suspend fun gateFor(key: RemoteLibraryKey): Mutex = mutex.withLock { publicationGates.getOrPut(key, ::Mutex) }

    private fun updateStatus(key: RemoteLibraryKey, status: RemoteLibrarySyncStatus) {
        _statuses.value = _statuses.value + (key to status)
    }

    private fun RefreshReport.merge(other: RefreshReport) = RefreshReport(
        succeeded = succeeded + other.succeeded,
        failures = failures + other.failures,
        skipped = skipped + other.skipped,
    )

    companion object { const val DEFAULT_MAX_CONCURRENT_LIBRARIES = 2 }
}
