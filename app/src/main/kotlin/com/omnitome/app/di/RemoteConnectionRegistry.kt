package com.omnitome.app.di

import android.content.Context
import com.omnitome.data.local.LocalLibraryRepository
import com.omnitome.data.remote.AudiobookshelfClient
import com.omnitome.data.remote.AudiobookshelfDownloadTransport
import com.omnitome.data.remote.AudiobookshelfPlaybackResolver
import com.omnitome.data.remote.AudiobookshelfServicePlaybackResolver
import com.omnitome.data.remote.AudiobookshelfSource
import com.omnitome.data.remote.AudiobookshelfSourceAdapter
import com.omnitome.data.remote.AudioDownloadRequest
import com.omnitome.data.remote.AudioDownloadResponse
import com.omnitome.data.remote.ConnectionStore
import com.omnitome.data.remote.KeystoreTokenStore
import com.omnitome.data.remote.createPlexAdapterEntry
import com.omnitome.data.remote.PlexAuthClient
import com.omnitome.data.remote.PlexAuthorizationResult
import com.omnitome.data.remote.PlexServerResource
import com.omnitome.data.remote.savePlexAccessToken
import com.omnitome.data.remote.CredentialAvailability
import com.omnitome.data.remote.ProviderCredential
import com.omnitome.data.remote.RemoteConnectionConfig
import com.omnitome.data.remote.RemoteDownloadBackend
import com.omnitome.data.remote.RemoteSourceAdapter
import com.omnitome.data.remote.ServerAddress
import com.omnitome.data.remote.TokenCoordinator
import com.omnitome.data.remote.credentialAvailability
import com.omnitome.model.Book
import com.omnitome.model.records.RecordsRepository
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.RemoteProvider
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import com.omnitome.playback.PlaybackController
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.ResolvedPlaybackSession
import java.util.UUID
import java.util.IdentityHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class RemoteConnectionAuthState { CONNECTED, NEEDS_SIGN_IN, ERROR }

/** Missing credentials make one source ineligible without hiding its cached state. */
internal fun restoreAuthState(hasCredential: Boolean): RemoteConnectionAuthState =
    if (hasCredential) RemoteConnectionAuthState.CONNECTED else RemoteConnectionAuthState.NEEDS_SIGN_IN

data class RemoteConnectionStatus(
    val config: RemoteConnectionConfig,
    val authState: RemoteConnectionAuthState,
    val lastError: String? = null,
    val discoveredLibraries: List<SourceLibrary> = emptyList(),
)

data class RemoteConnectionState(
    val connections: List<RemoteConnectionStatus> = emptyList(),
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
) {
    val isConnected: Boolean get() = connections.any { it.authState == RemoteConnectionAuthState.CONNECTED }
}

/** Safe to show in offline-transfer recovery errors; it is never endpoint or credential data. */
internal fun RemoteConnectionConfig?.downloadSourceLabel(): String = when (val config = this) {
    null -> "Remote source"
    else -> config.displayName.takeIf(String::isNotBlank) ?: when (config.provider) {
        RemoteProvider.AUDIOBOOKSHELF -> "Audiobookshelf"
        RemoteProvider.PLEX -> "Plex"
    }
}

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

/**
 * Runs the destructive half of connection removal in one explicit, testable order.
 *
 * The callbacks are deliberately account/entry scoped.  In particular, preserving
 * completed transfers must happen after the entry has stopped producing work and its
 * playback sessions have been drained, but before remote catalog rows are deleted.
 */
internal class RemoteRemovalLifecycle(
    private val cancelEntryWork: suspend () -> Unit,
    private val closeSessions: suspend () -> Unit,
    private val preserveCompletedForAccount: suspend () -> Set<String>,
    private val detachRecords: suspend () -> Unit,
    private val deleteCatalog: suspend (preservedBookIds: Set<String>) -> Unit,
    private val invalidateRefreshes: suspend () -> Unit,
    private val deleteIndex: suspend () -> Unit,
    private val clearArtwork: suspend (preservedRefs: Set<SourceBookRef>) -> Unit,
    private val deleteCredentials: suspend () -> Unit,
    private val deleteConfiguration: suspend () -> Unit,
    private val removeRouting: suspend () -> Unit,
    private val preservedArtworkRefs: suspend (preservedBookIds: Set<String>) -> Set<SourceBookRef> = { emptySet() },
) {
    suspend fun run(): Set<String> {
        var firstFailure: Throwable? = null
        suspend fun step(action: suspend () -> Unit) {
            try {
                action()
            } catch (error: Throwable) {
                if (firstFailure == null) firstFailure = error
            }
        }

        step(cancelEntryWork)
        step(closeSessions)
        val preserved = try {
            preserveCompletedForAccount()
        } catch (error: Throwable) {
            // Preservation is the one preparation step that cannot be safely continued after a
            // failure: deleting the catalog with an unknown preserved set could lose offline data.
            throw RemoteRemovalPreparationException(error)
        }
        val preservedRefs = try {
            preservedArtworkRefs(preserved)
        } catch (error: Throwable) {
            throw RemoteRemovalPreparationException(error)
        }
        step(detachRecords)
        step { deleteCatalog(preserved) }
        step(invalidateRefreshes)
        step(deleteIndex)
        step { clearArtwork(preservedRefs) }
        step(deleteCredentials)
        step(deleteConfiguration)
        // Routing/state teardown is deliberately last but must run even when an earlier local
        // cleanup callback failed, otherwise a cancelled entry can remain visibly active.
        step(removeRouting)
        firstFailure?.let { throw it }
        return preserved
    }
}

/** Signals that removal must be rolled back before any durable source data is deleted. */
internal class RemoteRemovalPreparationException(cause: Throwable) : IllegalStateException(
    "Remote connection removal could not prepare preserved offline state",
    cause,
)

/** Owns all configured remote accounts; no catalog operation selects an implicit connection. */
class RemoteConnectionRegistry(
    context: Context,
    private val scope: CoroutineScope,
    private val localLibrary: LocalLibraryRepository,
    private val recordsRepository: RecordsRepository,
    private val playbackController: PlaybackController,
    private val preserveOfflineBooksForAccount: suspend (String) -> Set<String> = { emptySet() },
    private val deleteIndexForAccount: suspend (String) -> Unit = {},
    private val invalidateRefreshesForAccount: suspend (String) -> Unit = {},
    private val invalidateRefreshForLibrary: suspend (RemoteLibraryKey) -> Unit = {},
    private val allowRefreshesForAccount: suspend (String) -> Unit = {},
    private val allowRefreshForLibrary: suspend (RemoteLibraryKey) -> Unit = {},
) : com.omnitome.app.ui.remote.RemoteCatalogGateway {
    private val appContext = context.applicationContext
    private val plexArtwork = com.omnitome.data.remote.PlexArtworkCache(appContext)
    private val credentials = KeystoreTokenStore(appContext)
    private val store = ConnectionStore(appContext, credentials)
    private val operations = Mutex()
    private val router = ConnectionEntryRouter()
    private val entries = mutableMapOf<String, RegistryEntry>()
    private val retiring = mutableSetOf<String>()
    private val _state = MutableStateFlow(RemoteConnectionState())
    override val connections: StateFlow<RemoteConnectionState> = _state.asStateFlow()
    val state: StateFlow<RemoteConnectionState> get() = connections
    private val restored = CompletableDeferred<Unit>()
    private val sessionOwners = IdentitySessionOwners<OwnedSession>()
    private var pendingPlex: PendingPlexAuthorization? = null

    val playbackResolver: RemotePlaybackResolver = object : RemotePlaybackResolver {
        override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession {
            val entry = operations.withLock {
                entries[ref.account.connectionId]?.takeIf { it.adapter.account == ref.account && it.config.connectionId !in retiring }
            } ?: error("Remote connection is not active")
            val opened = router.withAdapter(ref.account) { adapter ->
                val owner = adapter.playbackResolver
                owner.openBook(ref) to owner
            }
            val session = opened.first
            val resolver = opened.second
            val accepted = operations.withLock {
                if (entries[ref.account.connectionId] === entry && ref.account.connectionId !in retiring) {
                    sessionOwners.put(session, OwnedSession(entry, resolver))
                    true
                } else false
            }
            if (!accepted) {
                resolver.closeSession(session)
                error("Remote connection changed while opening playback")
            }
            return session
        }
        override suspend fun closeSession(session: ResolvedPlaybackSession) {
            val owner = operations.withLock { sessionOwners.remove(session) }
            owner?.resolver?.closeSession(session)
        }
    }

    fun restore() {
        scope.launch {
            try {
                val configuration = runCatching { store.readConfiguration() }.getOrElse {
                    _state.value = RemoteConnectionState(errorMessage = it.safeMessage())
                    return@launch
                }
                configuration.connections.forEach { config -> restoreOne(config) }
            } finally {
                restored.complete(Unit)
            }
        }
    }

    suspend fun awaitRestored() = restored.await()

    suspend fun addAudiobookshelf(
        serverInput: String,
        username: String,
        password: String,
        cleartextAcknowledged: Boolean,
    ): Result<RemoteConnectionConfig> = operations.withLock {
        _state.value = _state.value.copy(isBusy = true, errorMessage = null)
        val temporaryRef = "credential:pending:${UUID.randomUUID()}"
        try {
            val address = ServerAddress.parse(serverInput)
            address.requireCleartextAcknowledgement(cleartextAcknowledged)
            val temporary = TokenCoordinator(AudiobookshelfClient(address, cleartextAcknowledged), credentials.tokenStore(temporaryRef))
            val session = temporary.login(username, password)
            val existing = _state.value.connections.map { it.config }.firstOrNull {
                it.provider == RemoteProvider.AUDIOBOOKSHELF && it.address == address.baseUrl && it.userId == session.userId
            }
            val id = existing?.connectionId ?: UUID.randomUUID().toString()
            val ref = existing?.credentialRef ?: "credential:$id"
            val pair = checkNotNull(credentials.tokenStore(temporaryRef).read())
            credentials.tokenStore(ref).write(pair)
            credentials.delete(temporaryRef)
            val config = RemoteConnectionConfig(
                connectionId = id, provider = RemoteProvider.AUDIOBOOKSHELF,
                displayName = existing?.displayName ?: (session.username ?: username), address = address.baseUrl,
                username = session.username ?: username, userId = session.userId, credentialRef = ref,
                enabledLibraryIds = existing?.enabledLibraryIds ?: emptySet(), cleartextAcknowledged = cleartextAcknowledged,
            )
            store.upsert(config)
            install(config)
            // Discover selectable libraries immediately after login. A transient discovery
            // failure leaves the durable, connected source intact so the user can retry.
            libraries(config.connectionId)
            Result.success(config)
        } catch (cancelled: CancellationException) {
            credentials.delete(temporaryRef)
            throw cancelled
        } catch (error: Exception) {
            credentials.delete(temporaryRef)
            _state.value = _state.value.copy(isBusy = false, errorMessage = error.safeMessage())
            Result.failure(error)
        }
    }

    /** Browser ownership is UI-side; this registry only owns the short-lived PIN and credentials. */
    suspend fun beginPlexAuthorization(): Result<String> = operations.withLock {
        try {
            val client = PlexAuthClient(plexClientIdentifier())
            val pin = client.beginPin()
            pendingPlex = PendingPlexAuthorization(client, pin.id)
            Result.success(pin.linkUrl)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /** Returns null while the browser authorization is still pending. */
    suspend fun completePlexAuthorization(): Result<List<PlexServerResource>?> = operations.withLock {
        val pending = pendingPlex ?: return@withLock Result.failure(IllegalStateException("Start Plex authorization first"))
        try {
            when (val result = pending.client.pollPin(pending.pinId)) {
                PlexAuthorizationResult.Pending -> Result.success(null)
                PlexAuthorizationResult.Expired -> {
                    pendingPlex = null
                    Result.failure(IllegalStateException("Plex authorization expired. Try again."))
                }
                is PlexAuthorizationResult.Authorized -> {
                    val servers = pending.client.discoverServers(result.accountToken)
                    pendingPlex = pending.copy(servers = servers)
                    Result.success(servers)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun addPlexServer(machineIdentifier: String, endpoint: String): Result<Unit> = operations.withLock {
        val pending = pendingPlex ?: return@withLock Result.failure(IllegalStateException("Authorize Plex before selecting a server"))
        val server = pending.servers.firstOrNull { it.machineIdentifier == machineIdentifier }
            ?: return@withLock Result.failure(IllegalArgumentException("Selected Plex server is no longer available"))
        if (endpoint !in server.connections.map { it.uri }) return@withLock Result.failure(IllegalArgumentException("Selected Plex endpoint is not trusted"))
        try {
            val address = ServerAddress.parse(endpoint)
            val existing = _state.value.connections.map { it.config }.firstOrNull {
                it.provider == RemoteProvider.PLEX && it.serverIdentity == server.machineIdentifier
            }
            val id = existing?.connectionId ?: UUID.randomUUID().toString()
            val ref = existing?.credentialRef ?: "credential:$id"
            savePlexAccessToken(credentials, ref, server.accessToken)
            val config = RemoteConnectionConfig(
                connectionId = id,
                provider = RemoteProvider.PLEX,
                displayName = existing?.displayName ?: server.name,
                address = address.baseUrl,
                userId = "plex:${server.machineIdentifier}",
                enabledLibraryIds = existing?.enabledLibraryIds.orEmpty(),
                serverIdentity = server.machineIdentifier,
                credentialRef = ref,
            )
            store.upsert(config)
            install(config)
            val found = libraries(config.connectionId).getOrThrow()
            val initial = initialPlexLibrary(existing != null, found)
            if (initial != null) {
                val enabled = config.copy(enabledLibraryIds = setOf(initial.id))
                store.upsert(enabled)
                updateStatus(id) { it.copy(config = enabled) }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun rename(connectionId: String, displayName: String): Result<Unit> = operations.withLock {
        val cleaned = displayName.trim()
        if (cleaned.isBlank()) return@withLock Result.failure(IllegalArgumentException("Source name cannot be blank"))
        if (connectionId in retiring) return@withLock Result.failure(IllegalStateException("Remote connection is retiring"))
        val status = _state.value.connections.firstOrNull { it.config.connectionId == connectionId }
            ?: return@withLock Result.failure(IllegalArgumentException("Unknown remote connection"))
        try {
            val updated = status.config.copy(displayName = cleaned)
            store.upsert(updated)
            updateStatus(connectionId) { it.copy(config = updated) }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) { Result.failure(error) }
    }

    suspend fun reconnect(connectionId: String): Result<Unit> = operations.withLock {
        if (connectionId in retiring) return@withLock Result.failure(IllegalStateException("Remote connection is retiring"))
        val config = _state.value.connections.firstOrNull { it.config.connectionId == connectionId }?.config
            ?: return@withLock Result.failure(IllegalArgumentException("Unknown remote connection"))
        try {
            install(config)
            libraries(connectionId)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            updateStatus(connectionId) { it.copy(authState = RemoteConnectionAuthState.ERROR, lastError = error.safeMessage()) }
            Result.failure(error)
        }
    }

    suspend fun cancelPlexAuthorization(): Result<Unit> = operations.withLock {
        pendingPlex = null
        Result.success(Unit)
    }

    suspend fun remove(connectionId: String): Result<Unit> {
        val removal = operations.withLock {
            val entry = entries[connectionId]
            val status = _state.value.connections.firstOrNull { it.config.connectionId == connectionId }
                ?: return@withLock Result.failure(IllegalArgumentException("Unknown remote connection"))
            if (!retiring.add(connectionId)) return@withLock Result.failure(IllegalStateException("Remote connection is retiring"))
            val activeBook = playbackController.currentBook.value
            val source = activeBook?.sourceRef
            val stop = source?.takeIf { it.account == SourceAccount(status.config.connectionId, status.config.userId) }
                ?.let { active -> sessionOwners.entriesMatching { it.entry === entry }.any { (session, _) -> session.book == active } } == true
            Result.success(Removal(entry, status, stop, activeBook?.id))
        }.getOrElse { return Result.failure(it) }

        var pendingCancellation: CancellationException? = null
        var lifecycleFailure: Throwable? = null
        var preparationFailed = false
        try {
            withContext(NonCancellable) {
                val ids = try {
                    localLibrary.bookIdsForSource(connectionId).toSet()
                } catch (error: Throwable) {
                    if (lifecycleFailure == null) lifecycleFailure = error
                    emptySet()
                }
                if (removal.stopPlayback) {
                    try {
                        playbackController.stopAndFlush(removal.expectedCatalogBookId)
                    } catch (cancelled: CancellationException) {
                        if (pendingCancellation == null) pendingCancellation = cancelled
                    } catch (error: Throwable) {
                        if (lifecycleFailure == null) lifecycleFailure = error
                    }
                }
                // Stop the entry first, then drain only its sessions. The lifecycle itself runs
                // outside the registry mutex so provider close calls cannot block other sources.
                val lifecycle = RemoteRemovalLifecycle(
                    cancelEntryWork = { removal.entry?.job?.cancel() },
                    closeSessions = {
                        try {
                            removal.entry?.let { closeSessionsFor(it) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Ownership has already been removed; local retirement can finish.
                        }
                    },
                    preserveCompletedForAccount = { preserveOfflineBooksForAccount(connectionId) },
                    preservedArtworkRefs = { preservedIds ->
                        val refs = preservedIds.mapNotNull { localLibrary.book(it)?.sourceRef }.toSet()
                        check(refs.size == preservedIds.size) { "Preserved offline book is missing source metadata" }
                        refs
                    },
                    detachRecords = { recordsRepository.detach(ids) },
                    deleteCatalog = { preserved -> localLibrary.deleteBooksForSource(connectionId, preserved) },
                    invalidateRefreshes = { invalidateRefreshesForAccount(connectionId) },
                    deleteIndex = { deleteIndexForAccount(connectionId) },
                    clearArtwork = { preservedRefs -> removal.entry?.cleanup?.invoke(preservedRefs) },
                    deleteCredentials = { credentials.delete(removal.status.config.credentialRef) },
                    deleteConfiguration = { store.remove(connectionId) },
                    removeRouting = {
                        operations.withLock {
                            if (entries[connectionId] === removal.entry) {
                                router.remove(connectionId)
                                entries.remove(connectionId)
                                publish(_state.value.connections.filterNot { it.config.connectionId == connectionId })
                            }
                            retiring.remove(connectionId)
                        }
                    },
                )
                try {
                    lifecycle.run()
                } catch (preparation: RemoteRemovalPreparationException) {
                    preparationFailed = true
                    val cause = preparation.cause
                    if (cause is CancellationException) {
                        if (pendingCancellation == null) pendingCancellation = cause
                    } else if (lifecycleFailure == null) {
                        lifecycleFailure = cause ?: preparation
                    }
                } catch (cancelled: CancellationException) {
                    if (pendingCancellation == null) pendingCancellation = cancelled
                } catch (error: Throwable) {
                    if (lifecycleFailure == null) lifecycleFailure = error
                } finally {
                    if (preparationFailed) {
                        restoreAfterFailedRemoval(removal)
                    } else {
                        // Even a failed callback must not leave a cancelled entry routable.
                        operations.withLock {
                            if (entries[connectionId] === removal.entry) {
                                router.remove(connectionId)
                                entries.remove(connectionId)
                                publish(_state.value.connections.filterNot { it.config.connectionId == connectionId })
                            }
                            retiring.remove(connectionId)
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (pendingCancellation == null) pendingCancellation = cancelled
        } catch (error: Throwable) {
            if (lifecycleFailure == null) lifecycleFailure = error
        }
        pendingCancellation?.let { throw it }
        return lifecycleFailure?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    private suspend fun restoreAfterFailedRemoval(removal: Removal) = operations.withLock {
        val entry = removal.entry
        if (entry != null && entries[removal.status.config.connectionId] === entry) {
            val restoredJob = Job(scope.coroutineContext[Job])
            router.install(entry.adapter, restoredJob)
            entries[removal.status.config.connectionId] = entry.copy(job = restoredJob)
            publish(_state.value.connections.filterNot { it.config.connectionId == removal.status.config.connectionId } + removal.status)
        }
        retiring.remove(removal.status.config.connectionId)
    }

    override suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean): Result<Unit> = operations.withLock {
        if (key.account.connectionId in retiring) return@withLock Result.failure(IllegalStateException("Remote connection is retiring"))
        val status = _state.value.connections.firstOrNull { it.config.connectionId == key.account.connectionId && it.config.userId == key.account.userId }
            ?: return@withLock Result.failure(IllegalArgumentException("Unknown remote connection"))
        val ids = status.config.enabledLibraryIds.toMutableSet().apply {
            if (enabled) add(key.libraryId) else remove(key.libraryId)
        }
        return@withLock try {
            if (!enabled) invalidateRefreshForLibrary(key)
            val updated = status.config.copy(enabledLibraryIds = ids)
            store.upsert(updated)
            updateStatus(updated.connectionId) { it.copy(config = updated) }
            if (enabled) allowRefreshForLibrary(key)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override suspend fun libraries(connectionId: String): Result<List<SourceLibrary>> = router.libraries(connectionId).also { result ->
        result.getOrNull()?.let { libraries -> updateStatus(connectionId) { it.copy(discoveredLibraries = libraries) } }
    }
    override suspend fun books(account: SourceAccount, libraryId: String, page: Int): Result<SourcePage> = router.books(account, libraryId, page)
    override suspend fun cover(ref: SourceBookRef): Result<String?> {
        plexArtwork.cached(ref)?.let { return Result.success(it.toString()) }
        val result = router.cover(ref)
        if (result.isFailure) {
            plexArtwork.cached(ref, allowStale = true)?.let { return Result.success(it.toString()) }
        }
        return result
    }
    override suspend fun prepareBook(ref: SourceBookRef): Result<Book> {
        val existing = localLibrary.book(com.omnitome.model.source.SourceIdentity.bookId(ref))
        if (existing?.sourceRef == ref) return Result.success(existing)
        return fetchBook(ref)
    }

    private suspend fun fetchBook(ref: SourceBookRef): Result<Book> = try {
        val entry = operations.withLock { entries[ref.account.connectionId]?.takeIf { it.adapter.account == ref.account } }
            ?: error("Remote connection is not active")
        val metadata = router.book(ref).getOrThrow()
        val cover = cover(ref).getOrNull()
        val book = metadata.copy(cover = cover?.let(android.net.Uri::parse))
        operations.withLock {
            check(entries[ref.account.connectionId] === entry) { "Remote connection changed while opening book" }
            localLibrary.saveSourceBook(book)
        }
        Result.success(book)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun downloadBackend(account: SourceAccount) = router.downloadBackendFor(account)

    /** A durable connection label remains available while credentials are expired. */
    fun downloadSourceLabel(account: SourceAccount): String = state.value.connections
        .firstOrNull { it.config.connectionId == account.connectionId && it.config.userId == account.userId }
        ?.config
        .downloadSourceLabel()

    private suspend fun restoreOne(config: RemoteConnectionConfig) {
        operations.withLock {
            // A remove may race startup restoration. Re-read the authoritative collection while
            // holding the lifecycle lock so a stale startup snapshot cannot resurrect an entry.
            val stillConfigured = runCatching { store.readConfiguration().connections }
                .getOrDefault(emptyList()).any { it.connectionId == config.connectionId }
            if (!stillConfigured) return@withLock
            val credential = runCatching { credentials.read(config.credentialRef) }.getOrNull()
            if (config.credentialAvailability(credential) == CredentialAvailability.NEEDS_SIGN_IN) {
                publish(_state.value.connections + RemoteConnectionStatus(config, restoreAuthState(false)))
                return@withLock
            }
            try {
                install(config, credential)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                publish(_state.value.connections + RemoteConnectionStatus(config, RemoteConnectionAuthState.ERROR, error.safeMessage()))
            }
        }
    }

    private suspend fun install(config: RemoteConnectionConfig, credential: ProviderCredential? = null) {
        check(config.connectionId !in retiring) { "Remote connection is retiring" }
        val built = buildAdapter(config, credential)
        val adapter = built.adapter
        entries[config.connectionId]?.let { previous ->
            closeSessionsFor(previous)
            // Retire only after every owned session has been drained successfully. A failed
            // close leaves the old entry routable instead of publishing a half-retirement.
            previous.job.cancel()
        }
        val lifecycleJob = Job(scope.coroutineContext[Job])
        router.install(adapter, lifecycleJob)
        entries[config.connectionId] = RegistryEntry(config, adapter, lifecycleJob, built.cleanup)
        val retained = _state.value.connections.filterNot { it.config.connectionId == config.connectionId }
        publish(retained + RemoteConnectionStatus(config, RemoteConnectionAuthState.CONNECTED))
        allowRefreshesForAccount(config.connectionId)
    }

    private suspend fun buildAdapter(config: RemoteConnectionConfig, restoredCredential: ProviderCredential?): BuiltAdapter = when (config.provider) {
        RemoteProvider.AUDIOBOOKSHELF -> {
            val address = ServerAddress.parse(config.address)
            val coordinator = TokenCoordinator(AudiobookshelfClient(address, config.cleartextAcknowledged), credentials.tokenStore(config.credentialRef))
            val account = SourceAccount(config.connectionId, config.userId)
            val source = AudiobookshelfSource(coordinator, account)
            val artwork = com.omnitome.data.remote.RemoteArtworkCache(appContext, coordinator, account)
            val resolver = AudiobookshelfServicePlaybackResolver(AudiobookshelfPlaybackResolver(coordinator, address, account))
            val backend = AudiobookshelfDownloadTransport(coordinator, address, account, source::book)
            BuiltAdapter(
                AudiobookshelfSourceAdapter(source, artwork::cover, resolver, backend),
                artwork::clearExcept,
            )
        }
        RemoteProvider.PLEX -> {
            if (restoredCredential == null && credentials.read(config.credentialRef) == null) {
                throw IllegalStateException("Plex credentials are unavailable")
            }
            createPlexAdapterEntry(appContext, config, credentials, plexClientIdentifier()).let {
                BuiltAdapter(it.adapter, it.clearArtwork)
            }
        }
    }

    private fun plexClientIdentifier(): String = appContext.getSharedPreferences("remote_connection", Context.MODE_PRIVATE)
        .getString("plex_client_identifier", null)
        ?: UUID.randomUUID().toString().also { appContext.getSharedPreferences("remote_connection", Context.MODE_PRIVATE).edit().putString("plex_client_identifier", it).apply() }

    private fun updateStatus(connectionId: String, transform: (RemoteConnectionStatus) -> RemoteConnectionStatus) {
        publish(_state.value.connections.map { if (it.config.connectionId == connectionId) transform(it) else it })
    }
    private suspend fun closeSessionsFor(entry: RegistryEntry) {
        val sessions = sessionOwners.entriesMatching { it.entry === entry }
        // First sever every ownership record. A throwing resolver must not retain stale owners.
        sessions.forEach { (session, _) ->
            sessionOwners.remove(session)
        }
        var failure: Throwable? = null
        sessions.forEach { (session, owned) ->
            try {
                owned.resolver.closeSession(session)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
    private fun publish(statuses: List<RemoteConnectionStatus>) { _state.value = _state.value.copy(connections = statuses, isBusy = false) }
    private data class BuiltAdapter(
        val adapter: RemoteSourceAdapter,
        val cleanup: suspend (preservedRefs: Set<SourceBookRef>) -> Unit,
    )
    private data class RegistryEntry(
        val config: RemoteConnectionConfig,
        val adapter: RemoteSourceAdapter,
        val job: Job,
        val cleanup: suspend (preservedRefs: Set<SourceBookRef>) -> Unit,
    )
    private data class OwnedSession(val entry: RegistryEntry, val resolver: RemotePlaybackResolver)
    private data class Removal(val entry: RegistryEntry?, val status: RemoteConnectionStatus, val stopPlayback: Boolean, val expectedCatalogBookId: String?)
    private data class PendingPlexAuthorization(val client: PlexAuthClient, val pinId: String, val servers: List<PlexServerResource> = emptyList())
}


/** Only preselect an unambiguous audiobook library on the first connection. */
internal fun initialPlexLibrary(existing: Boolean, libraries: List<SourceLibrary>): SourceLibrary? =
    if (existing) null else libraries.singleOrNull {
        it.name.replace(" ", "").equals("audiobooks", ignoreCase = true)
    }
