package com.omnitome.app.ui.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omnitome.app.di.AppContainer
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.appViewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ConnectionViewModel(private val container: AppContainer) : ViewModel() {
    private val coordinator = container.remoteConnectionCoordinator

    val connection: StateFlow<RemoteConnectionState> = coordinator.state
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
                state.config?.let { config ->
                    if (_server.value.isBlank()) _server.value = config.address.baseUrl
                    if (_username.value.isBlank()) _username.value = config.username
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
            coordinator.connect(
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
        viewModelScope.launch { coordinator.disconnect() }
    }

    companion object {
        val factory = appViewModelFactory { ConnectionViewModel(it) }
    }
}
