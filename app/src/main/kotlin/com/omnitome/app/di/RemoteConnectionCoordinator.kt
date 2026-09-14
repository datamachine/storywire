package com.omnitome.app.di

import android.content.Context
import com.omnitome.data.local.LocalLibraryRepository
import com.omnitome.data.remote.AudiobookshelfClient
import com.omnitome.data.remote.AudiobookshelfDownloadBackend
import com.omnitome.data.remote.AudiobookshelfDownloadTransport
import com.omnitome.data.remote.AudiobookshelfPlaybackResolver
import com.omnitome.data.remote.AudiobookshelfServicePlaybackResolver
import com.omnitome.data.remote.AudiobookshelfSource
import com.omnitome.data.remote.ConnectionConfig
import com.omnitome.data.remote.ConnectionStore
import com.omnitome.data.remote.KeystoreTokenStore
import com.omnitome.data.remote.NotAuthenticatedException
import com.omnitome.data.remote.RemoteArtworkCache
import com.omnitome.data.remote.RemoteHttpException
import com.omnitome.data.remote.RemoteSecurityException
import com.omnitome.data.remote.RemoteUnsupportedPlaybackException
import com.omnitome.data.remote.ServerAddress
import com.omnitome.data.remote.TokenCoordinator
import com.omnitome.model.Book
import com.omnitome.model.source.BookSource
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.playback.PlaybackController
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.model.records.RecordsRepository
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RemoteConnectionState(
    val config: ConnectionConfig? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
) {
    val isConnected: Boolean get() = config != null && errorMessage == null
}

internal fun remoteConnectionErrorMessage(error: Throwable?): String = when (error) {
    is NotAuthenticatedException -> "We couldn't sign you in. Check your username and password."
    is RemoteHttpException -> when (error.statusCode) {
        401, 403 -> "We couldn't sign you in. Check your username and password."
        404 -> "The server was found, but Audiobookshelf could not find its API. Check the address."
        else -> "Audiobookshelf returned an error. Check the server and try again."
    }
    is RemoteSecurityException -> "We couldn't establish a trusted secure connection to this server."
    is RemoteUnsupportedPlaybackException -> "This server does not support the required audiobook connection."
    is IllegalArgumentException -> "Check the server address and try again."
    is IOException -> "We couldn't reach the server. Check the address and your network connection."
    null -> "We couldn't connect to the server. Try again."
    else -> "We couldn't connect to the server. Check the details and try again."
}

/** Owns the one-account remote lifecycle and the resolver injected into PlaybackService. */
class RemoteConnectionCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    private val localLibrary: LocalLibraryRepository,
    private val recordsRepository: RecordsRepository,
    private val playbackController: PlaybackController,
    private val onResolverChanged: (RemotePlaybackResolver?) -> Unit,
    private val onDownloadBackendChanged: (AudiobookshelfDownloadBackend?) -> Unit = {},
    private val preserveOfflineBooksForAccount: suspend (String) -> Set<String> = { emptySet() },
    private val onPlaybackStopped: () -> Unit = {},
    private val deleteIndexForAccount: suspend (String) -> Unit = {},
) : com.omnitome.app.ui.remote.RemoteCatalogGateway {
    private val appContext = context.applicationContext
    private val credentialStore = KeystoreTokenStore(appContext)
    private val connectionStore = ConnectionStore(appContext, credentialStore)
    private val operations = Mutex()
    private val _state = MutableStateFlow(RemoteConnectionState())
    val state: StateFlow<RemoteConnectionState> = _state.asStateFlow()
    override val connection: StateFlow<RemoteConnectionState> get() = state
    private val restoreComplete = CompletableDeferred<Unit>()

    private var active: ActiveConnection? = null

    fun restore() {
        scope.launch {
            try {
                operations.withLock {
                    val config = try { connectionStore.read() } catch (_: Exception) { null }
                        ?: return@withLock
                    val hasTokens = try {
                        credentialStore.tokenStore("credential:${config.connectionId}").read() != null
                    } catch (_: Exception) {
                        false
                    }
                    if (!hasTokens) {
                        _state.value = RemoteConnectionState(errorMessage = "Remote session expired; reconnect required")
                        return@withLock
                    }
                    activate(config)
                }
            } finally {
                restoreComplete.complete(Unit)
            }
        }
    }

    /** Completes after persisted connection state has been restored or rejected. */
    suspend fun awaitRestored() = restoreComplete.await()

    override suspend fun libraries(): Result<List<SourceLibrary>> = operations.withLock {
        remoteResult { it.source.libraries() }
    }

    override suspend fun books(libraryId: String, page: Int): Result<com.omnitome.model.source.SourcePage> =
        operations.withLock {
            remoteResult { it.source.books(libraryId, page) }
        }

    override suspend fun cover(ref: SourceBookRef): Result<String?> {
        // Snapshot the active connection under the lifecycle lock, then let the artwork request
        // run independently. A slow cover must not block connect, import, refresh, or disconnect.
        val connection = operations.withLock {
            active?.takeIf {
                ref.account == SourceAccount(it.config.connectionId, it.config.userId)
            }
        } ?: return Result.failure(IllegalStateException("Remote connection is not active"))
        return try {
            val uri = connection.artwork.cover(ref)?.toString()
            val stillActive = operations.withLock { active === connection }
            if (!stillActive) {
                // Disconnect can clear the cache while this request is in flight. Remove any
                // response that completed after that cleanup and keep it out of the new account.
                connection.artwork.clear()
                Result.failure(IllegalStateException("Remote connection changed while loading cover"))
            } else {
                Result.success(uri)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /** Fetches complete metadata and persists it without exposing remote credentials to the catalog. */
    override suspend fun importBook(ref: SourceBookRef): Result<Book> = operations.withLock {
        remoteResult { connection ->
            require(ref.account == SourceAccount(connection.config.connectionId, connection.config.userId)) {
                "Source account does not match the active connection"
            }
            val metadata = connection.source.book(ref)
            val cover = try {
                connection.artwork.cover(ref)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            metadata.copy(cover = cover).also { localLibrary.saveSourceBook(it) }
        }
    }

    override suspend fun selectLibrary(libraryId: String?): Result<Unit> = operations.withLock {
        val current = active ?: return@withLock Result.failure(IllegalStateException("Remote connection is not active"))
        try {
            connectionStore.setLibraryId(libraryId)
            val updated = current.copy(config = current.config.copy(libraryId = libraryId))
            active = updated
            _state.value = RemoteConnectionState(config = updated.config)
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun connect(
        serverInput: String,
        username: String,
        password: String,
        cleartextAcknowledged: Boolean,
    ): Result<ConnectionConfig> = operations.withLock {
        _state.value = RemoteConnectionState(isBusy = true)
        var newCredentialsStored = false
        var credentialRef: String? = null
        try {
            val address = ServerAddress.parse(serverInput)
            address.requireCleartextAcknowledgement(cleartextAcknowledged)
            // The token store is single-account by design; fully retire the old account before
            // replacing its credentials so an old bearer token cannot remain active.
            deactivate()
            val connectionId = UUID.randomUUID().toString()
            credentialRef = "credential:$connectionId"
            val client = AudiobookshelfClient(address, cleartextAcknowledged)
            val coordinator = TokenCoordinator(client, credentialStore.tokenStore(checkNotNull(credentialRef)))
            val session = coordinator.login(username, password)
            newCredentialsStored = true
            val config = ConnectionConfig(
                connectionId = connectionId,
                address = address,
                username = session.username ?: username,
                userId = session.userId,
                cleartextAcknowledged = cleartextAcknowledged,
            )
            connectionStore.save(config)
            activate(config, coordinator)
            _state.value = RemoteConnectionState(config = config)
            Result.success(config)
        } catch (cancelled: CancellationException) {
            if (newCredentialsStored) {
                credentialRef?.let { ref -> try { credentialStore.delete(ref) } catch (_: Exception) { } }
                try { connectionStore.clear() } catch (_: Exception) { }
            }
            throw cancelled
        } catch (error: Exception) {
            if (newCredentialsStored) {
                credentialRef?.let { ref -> try { credentialStore.delete(ref) } catch (_: Exception) { } }
                try { connectionStore.clear() } catch (_: Exception) { }
            }
            _state.value = RemoteConnectionState(errorMessage = error.safeMessage())
            Result.failure(error)
        }
    }

    suspend fun disconnect(): Result<Unit> = operations.withLock {
        val old = active
        if (old != null) {
            try {
                retirePlaybackAndDetach(old.config.connectionId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.value = RemoteConnectionState(config = old.config, errorMessage = error.safeMessage())
                return@withLock Result.failure(error)
            }
        }
        active = null
        onResolverChanged(null)
        onDownloadBackendChanged(null)
        val error = try {
            old?.coordinator?.disconnect()
            null
        } catch (failure: Exception) {
            failure
        }
        try { connectionStore.clear() } catch (_: Exception) { }
        old?.config?.connectionId?.let {
            detachRemoteCatalog(it)
        }
        try { old?.artwork?.clear() } catch (_: Exception) { }
        _state.value = RemoteConnectionState(errorMessage = error?.safeMessage())
        if (error == null) Result.success(Unit) else Result.failure(error)
    }

    fun source(): BookSource? = active?.source

    private suspend fun activate(config: ConnectionConfig, existing: TokenCoordinator? = null) {
        val coordinator = existing ?: TokenCoordinator(
            AudiobookshelfClient(config.address, config.cleartextAcknowledged),
            credentialStore.tokenStore("credential:${config.connectionId}"),
        )
        val account = SourceAccount(config.connectionId, config.userId)
        val source = AudiobookshelfSource(coordinator, account)
        val artwork = RemoteArtworkCache(appContext, coordinator, account)
        val resolver = AudiobookshelfServicePlaybackResolver(
            AudiobookshelfPlaybackResolver(coordinator, config.address, account),
        )
        val downloadBackend = AudiobookshelfDownloadBackend(
            account = account,
            source = source,
            transport = AudiobookshelfDownloadTransport(coordinator, config.address, account),
        )
        active = ActiveConnection(config, coordinator, source, artwork, resolver)
        onResolverChanged(resolver)
        onDownloadBackendChanged(downloadBackend)
        _state.value = RemoteConnectionState(config = config)
    }

    private suspend fun deactivate() {
        val old = active ?: return
        retirePlaybackAndDetach(old.config.connectionId)
        active = null
        onResolverChanged(null)
        onDownloadBackendChanged(null)
        try {
            old.coordinator.disconnect()
        } catch (_: Exception) {
            // Local cleanup must complete even when the server is offline.
        }
        try { connectionStore.clear() } catch (_: Exception) { }
        detachRemoteCatalog(old.config.connectionId)
        try { old.artwork.clear() } catch (_: Exception) { }
    }

    private suspend fun detachRemoteCatalog(connectionId: String) {
        val preserved = try {
            preserveOfflineBooksForAccount(connectionId)
        } catch (_: Exception) {
            // Retain the catalog if download state cannot be inspected; this protects offline
            // playback from a cleanup failure and lets the next startup reconcile it.
            return
        }
        try { localLibrary.deleteBooksForSource(connectionId, preserved) } catch (_: Exception) { }
        try { deleteIndexForAccount(connectionId) } catch (_: Exception) { }
    }

    private suspend fun retirePlaybackAndDetach(connectionId: String) {
        playbackController.connect()
        val catalogBookIds = localLibrary.bookIdsForSource(connectionId).toSet()
        val playingConnectionId = playbackController.currentBook.value
            ?.sourceRef
            ?.account
            ?.connectionId
        if (playingConnectionId == connectionId) {
            onPlaybackStopped()
            playbackController.stopAndFlush()
        }
        recordsRepository.detach(catalogBookIds)
    }

    private fun Throwable.safeMessage(): String = remoteConnectionErrorMessage(this)

    private suspend fun <T> remoteResult(block: suspend (ActiveConnection) -> T): Result<T> {
        val connection = active
            ?: return Result.failure(IllegalStateException("Remote connection is not active"))
        return try {
            Result.success(block(connection))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private data class ActiveConnection(
        val config: ConnectionConfig,
        val coordinator: TokenCoordinator,
        val source: BookSource,
        val artwork: RemoteArtworkCache,
        val resolver: RemotePlaybackResolver,
    )
}
