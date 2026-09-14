package com.omnitome.app.ui.remote

import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.model.source.RemoteLibraryKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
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

/** Coordinates independent library refreshes without allowing one source to block the others. */
class RemoteLibrarySyncCoordinator(
    private val index: RemoteLibraryIndex,
    private val syncer: RemoteLibraryIndexSyncer,
    private val isRefreshAllowed: suspend (RemoteLibraryKey) -> Boolean = { true },
    private val maxConcurrentLibraries: Int = DEFAULT_MAX_CONCURRENT_LIBRARIES,
) {
    private val _statuses = MutableStateFlow<Map<RemoteLibraryKey, RemoteLibrarySyncStatus>>(emptyMap())
    val statuses: StateFlow<Map<RemoteLibraryKey, RemoteLibrarySyncStatus>> = _statuses.asStateFlow()

    suspend fun refresh(keys: Set<RemoteLibraryKey>, force: Boolean): Result<RefreshReport> = try {
        val semaphore = Semaphore(maxConcurrentLibraries)
        val results = coroutineScope {
            keys.map { key -> async {
                semaphore.withPermit { refreshOne(key, force) }
            } }.awaitAll()
        }
        Result.success(results.fold(RefreshReport()) { report, next -> report.merge(next) })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private suspend fun refreshOne(key: RemoteLibraryKey, force: Boolean): RefreshReport {
        if (!isRefreshAllowed(key)) return RefreshReport(skipped = setOf(key))
        val lastSuccess = index.lastSuccessAtMs(key.account, key.libraryId)
        if (!force && !syncer.isStale(lastSuccess)) return RefreshReport(skipped = setOf(key))
        updateStatus(key, RemoteLibrarySyncStatus.Refreshing)
        return try {
            val outcome = syncer.sync(key.account, key.libraryId) { isRefreshAllowed(key) }.getOrThrow()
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

    private fun updateStatus(key: RemoteLibraryKey, status: RemoteLibrarySyncStatus) {
        _statuses.value = _statuses.value + (key to status)
    }

    private fun RefreshReport.merge(other: RefreshReport) = RefreshReport(
        succeeded = succeeded + other.succeeded,
        failures = failures + other.failures,
        skipped = skipped + other.skipped,
    )

    companion object {
        const val DEFAULT_MAX_CONCURRENT_LIBRARIES = 2
    }
}
