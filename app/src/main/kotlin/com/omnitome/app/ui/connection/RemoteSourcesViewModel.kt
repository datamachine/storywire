package com.omnitome.app.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omnitome.app.di.RemoteConnectionAuthState
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.RemoteConnectionStatus
import com.omnitome.app.di.appViewModelFactory
import com.omnitome.app.di.RemoteConnectionRegistry
import com.omnitome.app.di.remoteConnectionErrorMessage
import com.omnitome.model.source.RemoteProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class PlexAuthorizationRequest(val url: String)

data class PlexSourceServer(val name: String, val machineIdentifier: String, val endpoint: String)

interface RemoteSourcesGateway {
    val connections: StateFlow<RemoteConnectionState>
    suspend fun addAudiobookshelf(server: String, username: String, password: String, displayName: String, cleartextAcknowledged: Boolean): Result<Unit>
    suspend fun beginPlexAuthorization(): Result<PlexAuthorizationRequest>
    suspend fun completePlexAuthorization(): Result<List<PlexSourceServer>>
    suspend fun cancelPlexAuthorization(): Result<Unit> = Result.success(Unit)
    suspend fun selectPlexServer(server: PlexSourceServer): Result<Unit>
    suspend fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean): Result<Unit>
    suspend fun rename(connectionId: String, label: String): Result<Unit>
    suspend fun reconnect(connectionId: String): Result<Unit>
    suspend fun remove(connectionId: String): Result<Unit>
}

/** Maps registry details into UI-safe values; resource access tokens never leave this class. */
class RegistryRemoteSourcesGateway(private val registry: RemoteConnectionRegistry) : RemoteSourcesGateway {
    override val connections = registry.state

    override suspend fun addAudiobookshelf(
        server: String,
        username: String,
        password: String,
        displayName: String,
        cleartextAcknowledged: Boolean,
    ): Result<Unit> = registry.addAudiobookshelf(server, username, password, cleartextAcknowledged).map { config ->
        if (config.displayName != displayName) registry.rename(config.connectionId, displayName).getOrThrow()
    }

    override suspend fun beginPlexAuthorization(): Result<PlexAuthorizationRequest> =
        registry.beginPlexAuthorization().map(::PlexAuthorizationRequest)

    override suspend fun completePlexAuthorization(): Result<List<PlexSourceServer>> =
        registry.completePlexAuthorization().map { servers ->
            servers.orEmpty().mapNotNull { server ->
                server.connections.firstOrNull { !it.relay }?.let { endpoint ->
                    PlexSourceServer(server.name, server.machineIdentifier, endpoint.uri)
                }
            }
        }

    override suspend fun cancelPlexAuthorization(): Result<Unit> = registry.cancelPlexAuthorization()

    override suspend fun selectPlexServer(server: PlexSourceServer): Result<Unit> =
        registry.addPlexServer(server.machineIdentifier, server.endpoint)

    override suspend fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean): Result<Unit> {
        val status = registry.state.value.connections.firstOrNull { it.config.connectionId == connectionId }
            ?: return Result.failure(IllegalArgumentException("Unknown remote connection"))
        return registry.setLibraryEnabled(
            com.omnitome.model.source.RemoteLibraryKey(
                com.omnitome.model.source.SourceAccount(status.config.connectionId, status.config.userId), libraryId,
            ),
            enabled,
        )
    }
    override suspend fun rename(connectionId: String, label: String): Result<Unit> = registry.rename(connectionId, label)
    override suspend fun reconnect(connectionId: String): Result<Unit> = registry.reconnect(connectionId)
    override suspend fun remove(connectionId: String): Result<Unit> = registry.remove(connectionId)
}

data class RemoteSourceRow(
    val connectionId: String,
    val providerLabel: String,
    val label: String,
    val enabledLibraryDescription: String,
    val statusLabel: String,
    val status: RemoteConnectionStatus,
)

data class RemoteSourcesUiState(
    val rows: List<RemoteSourceRow> = emptyList(),
    val addMode: AddSourceMode? = null,
    val plexServers: List<PlexSourceServer> = emptyList(),
    val errorMessage: String? = null,
    val isBusy: Boolean = false,
)

enum class AddSourceMode { AUDIOBOOKSHELF, PLEX }

fun remoteSourceRemovalDescription(): String =
    "This removes the source, its saved library index, artwork, and incomplete transfers. Verified offline books and their records stay on this device."

class RemoteSourcesViewModel(
    private val gateway: RemoteSourcesGateway,
    private val plexAuthorizationLauncher: PlexAuthorizationLauncher,
    @Suppress("UNUSED_PARAMETER") private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) : ViewModel() {
    private val _state = MutableStateFlow(RemoteSourcesUiState())
    val state: StateFlow<RemoteSourcesUiState> = _state.asStateFlow()
    private var plexAuthorizationJob: Job? = null

    init {
        viewModelScope.launch {
            gateway.connections.collectLatest { connections ->
                _state.value = _state.value.copy(rows = connections.connections.map(::rowFor))
            }
        }
    }

    fun showAudiobookshelfForm() { _state.value = _state.value.copy(addMode = AddSourceMode.AUDIOBOOKSHELF, errorMessage = null) }
    fun dismissAdd() {
        val wasPlex = _state.value.addMode == AddSourceMode.PLEX
        if (wasPlex) {
            plexAuthorizationJob?.cancel()
            plexAuthorizationJob = null
            viewModelScope.launch { gateway.cancelPlexAuthorization() }
        }
        _state.value = _state.value.copy(addMode = null, plexServers = emptyList(), errorMessage = null, isBusy = false)
    }

    fun addAudiobookshelf(server: String, username: String, password: String, displayName: String, cleartextAcknowledged: Boolean) = launchAction {
        gateway.addAudiobookshelf(server, username, password, displayName.ifBlank { username }, cleartextAcknowledged)
            .fold(onSuccess = { dismissAdd() }, onFailure = ::showError)
    }

    fun startPlex() {
        plexAuthorizationJob?.cancel()
        val job = viewModelScope.launch {
            _state.value = _state.value.copy(isBusy = true, errorMessage = null, plexServers = emptyList())
            try {
                val request = gateway.beginPlexAuthorization().getOrElse { error ->
                    showError(error)
                    return@launch
                }
                _state.value = _state.value.copy(addMode = AddSourceMode.PLEX)
                plexAuthorizationLauncher.open(request.url)
                var returned = plexAuthorizationLauncher.awaitReturnOrCancellation()
                while (returned) {
                    val servers = gateway.completePlexAuthorization().getOrElse { error ->
                        showError(error)
                        gateway.cancelPlexAuthorization()
                        return@launch
                    }
                    if (servers.isNotEmpty()) {
                        _state.value = _state.value.copy(plexServers = servers)
                        break
                    }
                    returned = plexAuthorizationLauncher.awaitReturnOrCancellation()
                }
                if (!returned) gateway.cancelPlexAuthorization()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                showError(error)
            } finally {
                if (plexAuthorizationJob === currentCoroutineContext()[Job]) plexAuthorizationJob = null
                _state.value = _state.value.copy(isBusy = false)
            }
        }
        plexAuthorizationJob = job
    }

    fun selectPlexServer(server: PlexSourceServer) = launchAction {
        gateway.selectPlexServer(server).fold(
            onSuccess = {
                val remaining = _state.value.plexServers.filterNot { it.machineIdentifier == server.machineIdentifier }
                if (remaining.isEmpty()) dismissAdd() else _state.value = _state.value.copy(plexServers = remaining)
            },
            onFailure = ::showError,
        )
    }
    fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean) = launchAction {
        gateway.setLibraryEnabled(connectionId, libraryId, enabled).onFailure(::showError)
    }
    fun rename(connectionId: String, label: String) = launchAction { gateway.rename(connectionId, label).onFailure(::showError) }
    fun reconnect(connectionId: String) = launchAction { gateway.reconnect(connectionId).onFailure(::showError) }
    fun remove(connectionId: String) = launchAction { gateway.remove(connectionId).onFailure(::showError) }

    private fun launchAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            _state.value = _state.value.copy(isBusy = true, errorMessage = null)
            try { block() } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Throwable) { showError(error) }
            finally { _state.value = _state.value.copy(isBusy = false) }
        }
    }

    private fun showError(error: Throwable) { _state.value = _state.value.copy(errorMessage = remoteConnectionErrorMessage(error)) }
    private fun rowFor(status: RemoteConnectionStatus): RemoteSourceRow {
        val count = status.config.enabledLibraryIds.size
        return RemoteSourceRow(
            connectionId = status.config.connectionId,
            providerLabel = if (status.config.provider == RemoteProvider.PLEX) "Plex" else "Audiobookshelf",
            label = status.config.displayName,
            enabledLibraryDescription = "$count ${if (count == 1) "library" else "libraries"} enabled",
            statusLabel = when (status.authState) {
                RemoteConnectionAuthState.CONNECTED -> if (count == 0) "Disabled" else "Connected"
                RemoteConnectionAuthState.NEEDS_SIGN_IN -> "Needs sign-in"
                RemoteConnectionAuthState.ERROR -> "Unreachable"
            },
            status = status,
        )
    }

    companion object {
        val factory = appViewModelFactory { container ->
            RemoteSourcesViewModel(
                gateway = RegistryRemoteSourcesGateway(container.remoteConnectionRegistry),
                plexAuthorizationLauncher = AndroidPlexAuthorizationLauncher(container.appContext),
            )
        }
    }
}
