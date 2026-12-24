package app.storywire.player.di

import app.storywire.data.remote.AudioDownloadRequest
import app.storywire.data.remote.AudioDownloadResponse
import app.storywire.data.remote.RemoteDownloadBackend
import app.storywire.data.remote.RemoteProgressSync
import app.storywire.data.remote.RemoteSourceAdapter
import app.storywire.model.Book
import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import app.storywire.playback.RemotePlaybackResolver
import app.storywire.playback.ResolvedPlaybackSession
import java.util.IdentityHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Account-keyed adapter lookup with a generation check at every publication boundary.
 * It deliberately contains no Android persistence so its routing contract stays testable.
 */
internal class ConnectionEntryRouter {
    private val lock = Mutex()
    private val entries = mutableMapOf<String, RoutedEntry>()

    suspend fun install(adapter: RemoteSourceAdapter, lifecycleJob: Job = Job()) {
        lock.withLock {
            entries[adapter.account.connectionId] = RoutedEntry(
                adapter,
                (entries[adapter.account.connectionId]?.generation ?: 0L) + 1,
                lifecycleJob,
            )
        }
    }

    suspend fun remove(connectionId: String) {
        lock.withLock { entries.remove(connectionId)?.lifecycleJob?.cancel() }
    }

    suspend fun adapterFor(account: SourceAccount): RemoteSourceAdapter? = lock.withLock {
        entries[account.connectionId]?.adapter?.takeIf { it.account == account }
    }

    suspend fun resolverFor(account: SourceAccount): RemotePlaybackResolver? =
        adapterFor(account)?.playbackResolver

    suspend fun downloadBackendFor(account: SourceAccount): RemoteDownloadBackend? {
        val snapshot = lock.withLock {
            entries[account.connectionId]?.takeIf { it.adapter.account == account }
        } ?: return null
        val backend = snapshot.adapter.downloadBackend
        return object : RemoteDownloadBackend {
            override val account: SourceAccount = backend.account

            override suspend fun refreshBook(ref: SourceBookRef): Book =
                runOwned(snapshot) { backend.refreshBook(ref) }

            override suspend fun stream(
                request: AudioDownloadRequest,
                onResponse: suspend (AudioDownloadResponse) -> Unit,
                sink: suspend (ByteArray) -> Unit,
            ): AudioDownloadResponse = runWithLifecycle(snapshot.lifecycleJob) {
                backend.stream(request, onResponse, sink)
            }
        }
    }

    suspend fun progressSyncFor(account: SourceAccount): RemoteProgressSync? {
        val snapshot = lock.withLock {
            entries[account.connectionId]?.takeIf { it.adapter.account == account }
        } ?: return null
        val sync = snapshot.adapter.progressSync ?: return null
        return object : RemoteProgressSync {
            override val account: SourceAccount = sync.account

            override suspend fun fetchProgress(ref: SourceBookRef): RemoteBookProgress? =
                runWithLifecycle(snapshot.lifecycleJob) { sync.fetchProgress(ref) }

            override suspend fun pushProgress(ref: SourceBookRef, progress: RemoteBookProgress) =
                runWithLifecycle(snapshot.lifecycleJob) { sync.pushProgress(ref, progress) }
        }
    }

    suspend fun <T> withAdapter(
        account: SourceAccount,
        block: suspend (RemoteSourceAdapter) -> T,
    ): T {
        val snapshot = lock.withLock {
            entries[account.connectionId]?.takeIf { it.adapter.account == account }
        } ?: error("Remote connection is not active")
        return runOwned(snapshot, block)
    }

    suspend fun books(account: SourceAccount, libraryId: String, page: Int): Result<SourcePage> =
        request(account, "books") { it.books(libraryId, page) }

    suspend fun libraries(connectionId: String): Result<List<SourceLibrary>> {
        val snapshot = lock.withLock { entries[connectionId] } ?: return inactive()
        return try {
            val result = runOwned(snapshot) { it.libraries() }
            if (isCurrent(snapshot)) Result.success(result) else changed("libraries")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun book(ref: SourceBookRef): Result<Book> = request(ref.account, "book") { it.book(ref) }
    suspend fun cover(ref: SourceBookRef): Result<String?> = request(ref.account, "cover") { it.cover(ref)?.toString() }

    private suspend fun <T> request(
        account: SourceAccount,
        operation: String,
        block: suspend (RemoteSourceAdapter) -> T,
    ): Result<T> {
        val snapshot = lock.withLock {
            entries[account.connectionId]?.takeIf { it.adapter.account == account }
        } ?: return inactive()
        return try {
            val value = runOwned(snapshot, block)
            if (isCurrent(snapshot)) Result.success(value) else changed(operation)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun isCurrent(snapshot: RoutedEntry): Boolean = lock.withLock {
        entries[snapshot.adapter.account.connectionId] == snapshot
    }
    private suspend fun <T> runOwned(
        snapshot: RoutedEntry,
        block: suspend (RemoteSourceAdapter) -> T,
    ): T = runWithLifecycle(snapshot.lifecycleJob) { block(snapshot.adapter) }

    private suspend fun <T> runWithLifecycle(lifecycleJob: Job, block: suspend () -> T): T {
        val parentContext = currentCoroutineContext()
        val requestJob = Job(parentContext[Job])
        val cancellation = lifecycleJob.invokeOnCompletion { cause ->
            requestJob.cancel(
                cause as? CancellationException
                    ?: CancellationException("Remote connection was removed", cause),
            )
        }
        return try {
            withContext(parentContext + requestJob) { block() }
        } finally {
            cancellation.dispose()
            requestJob.cancel()
        }
    }
    private fun <T> inactive(): Result<T> = Result.failure(IllegalStateException("Remote connection is not active"))
    private fun <T> changed(operation: String): Result<T> = Result.failure(IllegalStateException("Remote connection changed while loading $operation"))
    private data class RoutedEntry(val adapter: RemoteSourceAdapter, val generation: Long, val lifecycleJob: Job)
}

/** Session ids are provider data and may collide; ownership is object-identity based. */
internal class IdentitySessionOwners<T> {
    private val lock = Any()
    private val owners = IdentityHashMap<ResolvedPlaybackSession, T>()
    fun put(session: ResolvedPlaybackSession, owner: T) = synchronized(lock) { owners[session] = owner }
    fun remove(session: ResolvedPlaybackSession): T? = synchronized(lock) { owners.remove(session) }
    fun entriesMatching(predicate: (T) -> Boolean): List<Pair<ResolvedPlaybackSession, T>> = synchronized(lock) {
        owners.entries.filter { predicate(it.value) }.map { it.key to it.value }
    }
}
