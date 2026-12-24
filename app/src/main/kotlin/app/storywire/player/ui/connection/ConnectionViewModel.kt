package app.storywire.player.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.AppContainer
import app.storywire.player.di.RemoteConnectionState
import app.storywire.player.di.appViewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ConnectionViewModel(private val container: AppContainer) : ViewModel() {
    private val registry = container.remoteConnectionRegistry

    val connection: StateFlow<RemoteConnectionState> = registry.state
    private val _server = MutableStateFlow("")
    private val _username = MutableStateFlow("")
    private val _password = MutableStateFlow("")
    private val _cleartextAcknowledged = MutableStateFlow(false)

    val server: StateFlow<String> = _server.asStateFlow()
    val username: StateFlow<String> = _username.asStateFlow()
    val password: StateFlow<String> = _password.asStateFlow()
    val cleartextAcknowledged: StateFlow<Boolean> = _cleartextAcknowledged.asStateFlow()

    init {
        viewModelScope.launch {
            connection.collect { state ->
                state.connections.firstOrNull()?.config?.let { config ->
                    if (_server.value.isBlank()) _server.value = config.address
                    if (_username.value.isBlank()) _username.value = config.username.orEmpty()
                    if (config.cleartextAcknowledged) _cleartextAcknowledged.value = true
                }
            }
        }
    }

    fun setServer(value: String) { _server.value = value }
    fun setUsername(value: String) { _username.value = value }
    fun setPassword(value: String) { _password.value = value }
    fun setCleartextAcknowledged(value: Boolean) { _cleartextAcknowledged.value = value }

    fun connect() {
        viewModelScope.launch {
            registry.addAudiobookshelf(
                serverInput = _server.value,
                username = _username.value,
                password = _password.value,
                cleartextAcknowledged = _cleartextAcknowledged.value,
            )
            // Passwords stay only in the form while a request is in flight.
            _password.value = ""
        }
    }

    fun disconnect() {
        viewModelScope.launch { registry.state.value.connections.firstOrNull()?.let { registry.remove(it.config.connectionId) } }
    }

    companion object {
        val factory = appViewModelFactory { ConnectionViewModel(it) }
    }
}
