package app.storywire.player.di

import android.content.Context
import androidx.core.content.edit
import app.storywire.player.BuildConfig
import app.storywire.data.local.LocalLibraryRepository
import app.storywire.data.remote.AudiobookshelfClient
import app.storywire.data.remote.AudiobookshelfDownloadTransport
import app.storywire.data.remote.AudiobookshelfPlaybackResolver
import app.storywire.data.remote.AudiobookshelfProgressSync
import app.storywire.data.remote.AudiobookshelfServicePlaybackResolver
import app.storywire.data.remote.AudiobookshelfSource
import app.storywire.data.remote.AudiobookshelfSourceAdapter
import app.storywire.data.remote.ConnectionStore
import app.storywire.data.remote.CredentialAvailability
import app.storywire.data.remote.KeystoreTokenStore
import app.storywire.data.remote.PlexAuthClient
import app.storywire.data.remote.PlexAuthorizationResult
import app.storywire.data.remote.PlexServerResource
import app.storywire.data.remote.ProviderCredential
import app.storywire.data.remote.RemoteConnectionConfig
import app.storywire.data.remote.RemoteProgressSync
import app.storywire.data.remote.RemoteSourceAdapter
import app.storywire.data.remote.ServerAddress
import app.storywire.data.remote.TokenCoordinator
import app.storywire.data.remote.createPlexAdapterEntry
import app.storywire.data.remote.credentialAvailability
import app.storywire.data.remote.discoverLibraries
import app.storywire.data.remote.discoverPlexLibraries
import app.storywire.data.remote.savePlexAccessToken
import app.storywire.data.remote.secureConnections
import app.storywire.model.Book
import app.storywire.model.records.RecordsRepository
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import app.storywire.playback.PlaybackController
import app.storywire.playback.RemotePlaybackResolver
import app.storywire.playback.ResolvedPlaybackSession
import app.storywire.player.sync.ProgressSyncConnections
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    private val onAuthenticated: (SourceAccount) -> Unit = {},
    private val allowRefreshForLibrary: suspend (RemoteLibraryKey) -> Unit = {},
    private val cancelProgressSyncForAccount: suspend (String) -> Unit = {},
    private val deleteProgressSyncForAccount: suspend (String) -> Unit = {},
    private val onProgressSyncEnabled: (SourceAccount) -> Unit = {},
    private val onProgressSyncDisabled: suspend (String) -> Unit = {},
) : app.storywire.player.ui.remote.RemoteCatalogGateway, ProgressSyncConnections {
    private val appContext = context.applicationContext
    private val plexArtwork = app.storywire.data.remote.PlexArtworkCache(appContext)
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
                syncProgress = existing?.syncProgress ?: false,
            )
            store.upsert(config)
            install(config)
            onAuthenticated(SourceAccount(config.connectionId, config.userId))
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

    suspend fun addPlexServer(machineIdentifier: String): Result<Unit> {
        fun existingServer() = state.value.connections.firstOrNull {
            it.config.provider == RemoteProvider.PLEX && it.config.serverIdentity == machineIdentifier
        }
        val (pending, previous) = operations.withLock { pendingPlex to existingServer() }
        val server = pending?.servers?.firstOrNull { it.machineIdentifier == machineIdentifier }
            ?: return Result.failure(IllegalArgumentException("Selected Plex server is no longer available"))
        return try {
            val discovery = server.discoverLibraries(plexClientIdentifier())
            operations.withLock {
                check(pendingPlex === pending && existingServer() === previous) { "Plex selection changed during discovery" }
                val existing = previous?.config
                val id = existing?.connectionId ?: UUID.randomUUID().toString()
                val ref = existing?.credentialRef ?: "credential:$id"
                check(id !in retiring) { "Remote connection is retiring" }
                val initial = initialPlexLibrary(existing != null, discovery.libraries)
                savePlexAccessToken(credentials, ref, server.accessToken)
                val config = RemoteConnectionConfig(
                    connectionId = id,
                    provider = RemoteProvider.PLEX,
                    displayName = existing?.displayName ?: server.name,
                    address = discovery.address,
                    plexConnections = server.secureConnections,
                    userId = "plex:${server.machineIdentifier}",
                    enabledLibraryIds = existing?.enabledLibraryIds ?: setOfNotNull(initial?.id),
                    serverIdentity = server.machineIdentifier,
                    credentialRef = ref,
                )
                store.upsert(config)
                install(config, libraries = discovery.libraries)
                onAuthenticated(SourceAccount(config.connectionId, config.userId))
                pendingPlex = null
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

    suspend fun reconnect(connectionId: String): Result<Unit> {
        val status = state.value.connections.firstOrNull { it.config.connectionId == connectionId }
            ?: return Result.failure(IllegalArgumentException("Unknown remote connection"))
        if (status.config.provider == RemoteProvider.PLEX) {
            return discoverPlex(status, reconnect = true).map { }
        }
        return operations.withLock {
            val config = state.value.connections.firstOrNull { it.config.connectionId == connectionId }?.config
                ?: return@withLock Result.failure(IllegalArgumentException("Unknown remote connection"))
            if (connectionId in retiring) return@withLock Result.failure(IllegalStateException("Remote connection is retiring"))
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
    }

    private suspend fun discoverPlex(
        status: RemoteConnectionStatus,
        reconnect: Boolean,
    ): Result<List<SourceLibrary>> {
        val config = status.config
        val id = config.connectionId
        fun isCurrent() = id !in retiring && state.value.connections.any { it === status }
        return try {
            val credential = operations.withLock {
                check(isCurrent()) { "Remote connection changed before discovery" }
                credentials.read(config.credentialRef)
            }
            val discovery = config.discoverPlexLibraries(credential, plexClientIdentifier())
            operations.withLock {
                check(isCurrent()) { "Remote connection changed during discovery" }
                val updated = config.copy(address = discovery.address)
                if (updated != config) store.upsert(updated)
                if (updated != config || reconnect) {
                    install(updated, libraries = discovery.libraries)
                } else {
                    updateStatus(id) { it.copy(discoveredLibraries = discovery.libraries) }
                }
            }
            Result.success(discovery.libraries)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val failure = if (config.plexConnections.isEmpty() && error is java.io.IOException) {
                PlexAddressUnavailable()
            } else error
            operations.withLock {
                if (reconnect && isCurrent()) {
                    updateStatus(id) { it.copy(authState = RemoteConnectionAuthState.ERROR, lastError = failure.safeMessage()) }
                }
            }
            Result.failure(failure)
        }
    }

    suspend fun cancelPlexAuthorization(): Result<Unit> = operations.withLock {
        pendingPlex = null
        Result.success(Unit)
    }

    suspend fun setProgressSyncEnabled(connectionId: String, enabled: Boolean): Result<Unit> = operations.withLock {
        if (connectionId in retiring) return@withLock Result.failure(IllegalStateException("Remote connection is retiring"))
        val status = _state.value.connections.firstOrNull { it.config.connectionId == connectionId }
            ?: return@withLock Result.failure(IllegalArgumentException("Unknown remote connection"))
        if (status.config.provider != RemoteProvider.AUDIOBOOKSHELF) {
            return@withLock Result.failure(IllegalArgumentException("Progress sync is not supported for this provider"))
        }
        try {
            val updated = status.config.copy(syncProgress = enabled)
            store.upsert(updated)
            updateStatus(connectionId) { it.copy(config = updated) }
            if (enabled) {
                onProgressSyncEnabled(SourceAccount(updated.connectionId, updated.userId))
            } else {
                onProgressSyncDisabled(connectionId)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    override fun isProgressSyncEnabled(account: SourceAccount): Boolean = _state.value.connections.any { status ->
        val config = status.config
        config.connectionId == account.connectionId &&
            config.userId == account.userId &&
            config.provider == RemoteProvider.AUDIOBOOKSHELF &&
            config.syncProgress &&
            config.connectionId !in retiring
    }

    override suspend fun progressSyncFor(account: SourceAccount): RemoteProgressSync? {
        awaitRestored()
        if (!isProgressSyncEnabled(account)) return null
        return router.progressSyncFor(account)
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
                    cancelEntryWork = {
                        cancelProgressSyncForAccount(connectionId)
                        removal.entry?.job?.cancel()
                    },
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
                    deleteProgressSync = { deleteProgressSyncForAccount(connectionId) },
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

    override suspend fun libraries(connectionId: String): Result<List<SourceLibrary>> {
        val status = state.value.connections.firstOrNull { it.config.connectionId == connectionId }
        if (status != null && status.config.provider == RemoteProvider.PLEX) {
            return discoverPlex(status, reconnect = false)
        }
        return router.libraries(connectionId).also { result ->
            result.getOrNull()?.let { libraries -> updateStatus(connectionId) { it.copy(discoveredLibraries = libraries) } }
        }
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
        val existing = localLibrary.book(app.storywire.model.source.SourceIdentity.bookId(ref))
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

    suspend fun downloadBackend(account: SourceAccount): app.storywire.data.remote.RemoteDownloadBackend? {
        awaitRestored()
        return router.downloadBackendFor(account)
    }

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

    private suspend fun install(
        config: RemoteConnectionConfig,
        credential: ProviderCredential? = null,
        libraries: List<SourceLibrary> = emptyList(),
    ) {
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
        publish(retained + RemoteConnectionStatus(config, RemoteConnectionAuthState.CONNECTED, discoveredLibraries = libraries))
        allowRefreshesForAccount(config.connectionId)
    }

    private suspend fun buildAdapter(config: RemoteConnectionConfig, restoredCredential: ProviderCredential?): BuiltAdapter = when (config.provider) {
        RemoteProvider.AUDIOBOOKSHELF -> {
            val address = ServerAddress.parse(config.address)
            val coordinator = TokenCoordinator(AudiobookshelfClient(address, config.cleartextAcknowledged), credentials.tokenStore(config.credentialRef))
            val account = SourceAccount(config.connectionId, config.userId)
            val source = AudiobookshelfSource(coordinator, account)
            val artwork = app.storywire.data.remote.RemoteArtworkCache(appContext, coordinator, account)
            val resolver = AudiobookshelfServicePlaybackResolver(
                AudiobookshelfPlaybackResolver(coordinator, address, account, BuildConfig.VERSION_NAME),
            )
            val backend = AudiobookshelfDownloadTransport(coordinator, address, account, source::book)
            BuiltAdapter(
                AudiobookshelfSourceAdapter(
                    source = source,
                    cover = artwork::cover,
                    playbackResolver = resolver,
                    downloadBackend = backend,
                    progressSync = AudiobookshelfProgressSync(coordinator, account),
                ),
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

    private fun plexClientIdentifier(): String {
        val preferences = appContext.getSharedPreferences("remote_connection", Context.MODE_PRIVATE)
        return preferences.getString("plex_client_identifier", null) ?: UUID.randomUUID().toString().also { id ->
            preferences.edit { putString("plex_client_identifier", id) }
        }
    }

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
