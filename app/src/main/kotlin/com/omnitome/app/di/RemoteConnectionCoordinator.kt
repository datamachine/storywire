package com.omnitome.app.di

import android.content.Context
import com.omnitome.data.local.LocalLibraryRepository
import com.omnitome.data.remote.AudiobookshelfClient
import com.omnitome.data.remote.AudiobookshelfPlaybackResolver
import com.omnitome.data.remote.AudiobookshelfServicePlaybackResolver
import com.omnitome.data.remote.AudiobookshelfSource
import com.omnitome.data.remote.ConnectionConfig
import com.omnitome.data.remote.ConnectionStore
import com.omnitome.data.remote.KeystoreTokenStore
import com.omnitome.data.remote.ServerAddress
import com.omnitome.data.remote.TokenCoordinator
import com.omnitome.model.source.BookSource
import com.omnitome.model.source.SourceAccount
import com.omnitome.playback.PlaybackController
import com.omnitome.playback.RemotePlaybackResolver
import java.util.UUID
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

/** Owns the one-account remote lifecycle and the resolver injected into PlaybackService. */
class RemoteConnectionCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    private val localLibrary: LocalLibraryRepository,
    private val playbackController: PlaybackController,
    private val onResolverChanged: (RemotePlaybackResolver?) -> Unit,
) {
    private val appContext = context.applicationContext
    private val connectionStore = ConnectionStore(appContext)
    private val tokenStore = KeystoreTokenStore(appContext)
    private val operations = Mutex()
    private val _state = MutableStateFlow(RemoteConnectionState())
    val state: StateFlow<RemoteConnectionState> = _state.asStateFlow()

    private var active: ActiveConnection? = null

    fun restore() {
        scope.launch {
            operations.withLock {
                val config = try { connectionStore.read() } catch (_: Exception) { null }
                    ?: return@withLock
                if (tokenStore.read() == null) {
                    _state.value = RemoteConnectionState(errorMessage = "Remote session expired; reconnect required")
                    return@withLock
                }
                activate(config)
            }
        }
    }

    suspend fun connect(
        serverInput: String,
        username: String,
        password: String,
        cleartextAcknowledged: Boolean,
    ): Result<ConnectionConfig> = operations.withLock {
        _state.value = RemoteConnectionState(isBusy = true)
        try {
            val address = ServerAddress.parse(serverInput)
            address.requireCleartextAcknowledgement(cleartextAcknowledged)
            // The token store is single-account by design; fully retire the old account before
            // replacing its credentials so an old bearer token cannot remain active.
            deactivate()
            val client = AudiobookshelfClient(address, cleartextAcknowledged)
            val coordinator = TokenCoordinator(client, tokenStore)
            val session = coordinator.login(username, password)
            val config = ConnectionConfig(
                connectionId = UUID.randomUUID().toString(),
                address = address,
                username = session.username ?: username,
                userId = session.userId,
                cleartextAcknowledged = cleartextAcknowledged,
            )
            connectionStore.save(config)
            activate(config, coordinator)
            _state.value = RemoteConnectionState(config = config)
            Result.success(config)
        } catch (error: Exception) {
            _state.value = RemoteConnectionState(errorMessage = error.safeMessage())
            Result.failure(error)
        }
    }

    suspend fun disconnect(): Result<Unit> = operations.withLock {
        val old = active
        playbackController.stop()
        active = null
        onResolverChanged(null)
        val error = try {
            old?.coordinator?.disconnect()
            null
        } catch (failure: Exception) {
            failure
        }
        try { connectionStore.clear() } catch (_: Exception) { }
        old?.config?.connectionId?.let {
            try { localLibrary.deleteBooksForSource(it) } catch (_: Exception) { }
        }
        _state.value = RemoteConnectionState(errorMessage = error?.safeMessage())
        if (error == null) Result.success(Unit) else Result.failure(error)
    }

    fun source(): BookSource? = active?.source

    private suspend fun activate(config: ConnectionConfig, existing: TokenCoordinator? = null) {
        val coordinator = existing ?: TokenCoordinator(
            AudiobookshelfClient(config.address, config.cleartextAcknowledged),
            tokenStore,
        )
        val account = SourceAccount(config.connectionId, config.userId)
        val source = AudiobookshelfSource(coordinator, account)
        val resolver = AudiobookshelfServicePlaybackResolver(
            AudiobookshelfPlaybackResolver(coordinator, config.address, account),
        )
        active = ActiveConnection(config, coordinator, source, resolver)
        onResolverChanged(resolver)
        _state.value = RemoteConnectionState(config = config)
    }

    private suspend fun deactivate() {
        val old = active ?: return
        playbackController.stop()
        active = null
        onResolverChanged(null)
        try {
            old.coordinator.disconnect()
        } catch (_: Exception) {
            // Local cleanup must complete even when the server is offline.
        }
        try { connectionStore.clear() } catch (_: Exception) { }
        try { localLibrary.deleteBooksForSource(old.config.connectionId) } catch (_: Exception) { }
    }

    private fun Throwable.safeMessage(): String = message
        ?.takeIf { it.isNotBlank() }
        ?: "Remote connection failed"

    private data class ActiveConnection(
        val config: ConnectionConfig,
        val coordinator: TokenCoordinator,
        val source: BookSource,
        val resolver: RemotePlaybackResolver,
    )
}
