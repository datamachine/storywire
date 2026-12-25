package app.storywire.player.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.RemoteConnectionAuthState
import app.storywire.player.di.RemoteConnectionState
import app.storywire.player.di.RemoteConnectionStatus
import app.storywire.player.di.appViewModelFactory
import app.storywire.player.di.RemoteConnectionRegistry
import app.storywire.player.di.remoteConnectionErrorMessage
import app.storywire.model.source.RemoteProvider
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

private class NoPlexServers : Exception()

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
    suspend fun setProgressSyncEnabled(connectionId: String, enabled: Boolean): Result<Unit> = Result.success(Unit)
    suspend fun rename(connectionId: String, label: String): Result<Unit>
    suspend fun discoverLibraries(connectionId: String): Result<Unit>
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
        registry.completePlexAuthorization().mapCatching { servers ->
            if (servers == null) return@mapCatching emptyList()
            servers.mapNotNull { server ->
                server.connections.firstOrNull { !it.relay }?.let { endpoint ->
                    PlexSourceServer(server.name, server.machineIdentifier, endpoint.uri)
                }
            }.ifEmpty { throw NoPlexServers() }
        }

    override suspend fun cancelPlexAuthorization(): Result<Unit> = registry.cancelPlexAuthorization()

    override suspend fun selectPlexServer(server: PlexSourceServer): Result<Unit> =
        registry.addPlexServer(server.machineIdentifier, server.endpoint)

    override suspend fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean): Result<Unit> {
        val status = registry.state.value.connections.firstOrNull { it.config.connectionId == connectionId }
            ?: return Result.failure(IllegalArgumentException("Unknown remote connection"))
        return registry.setLibraryEnabled(
            app.storywire.model.source.RemoteLibraryKey(
                app.storywire.model.source.SourceAccount(status.config.connectionId, status.config.userId), libraryId,
            ),
            enabled,
        )
    }
    override suspend fun setProgressSyncEnabled(connectionId: String, enabled: Boolean): Result<Unit> =
        registry.setProgressSyncEnabled(connectionId, enabled)
    override suspend fun rename(connectionId: String, label: String): Result<Unit> = registry.rename(connectionId, label)
    override suspend fun discoverLibraries(connectionId: String) = registry.libraries(connectionId).map { Unit }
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
    val supportsProgressSync: Boolean = false,
    val syncProgress: Boolean = false,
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
            val requested = mutableSetOf<String>()
            gateway.connections.collectLatest { connections ->
                _state.value = _state.value.copy(rows = connections.connections.map(::rowFor))
                for (status in connections.connections) {
                    if (status.authState != RemoteConnectionAuthState.CONNECTED) continue
                    val id = status.config.connectionId
                    if (!requested.add(id) || status.discoveredLibraries.isNotEmpty() || _state.value.isBusy) continue
                    viewModelScope.launch { gateway.discoverLibraries(id).onFailure(::showError) }
                }
            }
        }
    }

    fun showAudiobookshelfForm() { _state.value = _state.value.copy(addMode = AddSourceMode.AUDIOBOOKSHELF, errorMessage = null) }
    fun clearError() {
        if (_state.value.errorMessage != null) _state.value = _state.value.copy(errorMessage = null)
    }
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
        if (_state.value.isBusy) return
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
                        _state.value = _state.value.copy(
                            addMode = null,
                            errorMessage = if (error is NoPlexServers) {
                                "Signed in, but no directly accessible Plex servers were found."
                            } else "Plex sign-in could not finish. Tap Add Plex to try again.",
                        )
                        gateway.cancelPlexAuthorization()
                        return@launch
                    }
                    if (servers.isNotEmpty()) {
                        _state.value = _state.value.copy(plexServers = servers)
                        break
                    }
                    returned = plexAuthorizationLauncher.awaitReturnOrCancellation()
                }
                if (!returned) {
                    _state.value = _state.value.copy(addMode = null)
                    gateway.cancelPlexAuthorization()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.value = _state.value.copy(addMode = null)
                gateway.cancelPlexAuthorization()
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
            onSuccess = { dismissAdd() },
            onFailure = ::showError,
        )
    }
    fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean) = launchAction {
        gateway.setLibraryEnabled(connectionId, libraryId, enabled).onFailure(::showError)
    }
    fun setProgressSyncEnabled(connectionId: String, enabled: Boolean) = launchAction {
        gateway.setProgressSyncEnabled(connectionId, enabled).onFailure(::showError)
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
            enabledLibraryDescription = if (count == 0) "Choose a library" else "$count ${if (count == 1) "library" else "libraries"} enabled",
            statusLabel = when (status.authState) {
                RemoteConnectionAuthState.CONNECTED -> "Connected"
                RemoteConnectionAuthState.NEEDS_SIGN_IN -> "Needs sign-in"
                RemoteConnectionAuthState.ERROR -> "Unreachable"
            },
            status = status,
            supportsProgressSync = status.config.provider == RemoteProvider.AUDIOBOOKSHELF,
            syncProgress = status.config.syncProgress,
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
