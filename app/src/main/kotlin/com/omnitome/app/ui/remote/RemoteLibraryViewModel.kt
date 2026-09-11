package com.omnitome.app.ui.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omnitome.app.di.AppContainer
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.appViewModelFactory
import com.omnitome.data.remote.NotAuthenticatedException
import com.omnitome.data.remote.RemoteHttpException
import com.omnitome.data.remote.RemoteSecurityException
import com.omnitome.data.remote.RemoteUnsupportedPlaybackException
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceIdentity
import com.omnitome.model.source.SourceLibrary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemoteLibraryUiState(
    val libraries: List<SourceLibrary> = emptyList(),
    val selectedLibraryId: String? = null,
    val books: List<SourceBookSummary> = emptyList(),
    val nextPage: Int? = null,
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val importingIds: Set<String> = emptySet(),
    val importedIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
)

class RemoteLibraryViewModel(private val container: AppContainer) : ViewModel() {
    private val coordinator = container.remoteConnectionCoordinator
    private val _catalog = MutableStateFlow(RemoteLibraryUiState())

    val catalog: StateFlow<RemoteLibraryUiState> = _catalog.asStateFlow()
    val connection: StateFlow<RemoteConnectionState> = coordinator.state

    private var loadedConnectionId: String? = null

    init {
        viewModelScope.launch {
            coordinator.state.collectLatest { state ->
                val config = state.config
                if (!state.isConnected || config == null) {
                    loadedConnectionId = null
                    _catalog.value = RemoteLibraryUiState()
                } else if (loadedConnectionId != config.connectionId) {
                    loadedConnectionId = config.connectionId
                    refreshLibraries(config.libraryId)
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _catalog.update { it.copy(searchQuery = query) }
    }

    fun refresh() {
        val config = connection.value.config ?: return
        viewModelScope.launch { refreshLibraries(config.libraryId) }
    }

    fun selectLibrary(libraryId: String) {
        if (_catalog.value.isLoading) return
        viewModelScope.launch {
            val result = coordinator.selectLibrary(libraryId)
            if (result.isFailure) {
                showError(result.exceptionOrNull())
                return@launch
            }
            _catalog.update {
                it.copy(
                    selectedLibraryId = libraryId,
                    books = emptyList(),
                    nextPage = null,
                    errorMessage = null,
                )
            }
            loadPage(libraryId, 0, append = false)
        }
    }

    fun loadNextPage() {
        val state = _catalog.value
        val libraryId = state.selectedLibraryId ?: return
        val nextPage = state.nextPage ?: return
        if (state.isLoading || state.isLoadingMore) return
        viewModelScope.launch { loadPage(libraryId, nextPage, append = true) }
    }

    fun importBook(summary: SourceBookSummary) {
        val id = SourceIdentity.bookId(summary.ref)
        val state = _catalog.value
        if (id in state.importedIds || id in state.importingIds) return
        _catalog.update { it.copy(importingIds = it.importingIds + id, errorMessage = null) }
        viewModelScope.launch {
            try {
                val result = coordinator.importBook(summary.ref)
                result.onSuccess {
                    _catalog.update { current ->
                        current.copy(
                            importingIds = current.importingIds - id,
                            importedIds = current.importedIds + id,
                        )
                    }
                }.onFailure { error ->
                    showError(error)
                    _catalog.update { current -> current.copy(importingIds = current.importingIds - id) }
                }
            } catch (cancelled: CancellationException) {
                _catalog.update { current -> current.copy(importingIds = current.importingIds - id) }
                throw cancelled
            }
        }
    }

    fun clearError() {
        _catalog.update { it.copy(errorMessage = null) }
    }

    private suspend fun refreshLibraries(preferredLibraryId: String?) {
        _catalog.update { it.copy(isLoading = true, errorMessage = null, books = emptyList(), nextPage = null) }
        try {
            val result = coordinator.libraries()
            result.onSuccess { libraries ->
                val selected = preferredLibraryId?.takeIf { id -> libraries.any { it.id == id } }
                    ?: libraries.firstOrNull()?.id
                _catalog.update { it.copy(libraries = libraries, selectedLibraryId = selected) }
                if (selected != null) loadPage(selected, 0, append = false)
                else _catalog.update { it.copy(isLoading = false) }
            }.onFailure { error ->
                showError(error)
                _catalog.update { it.copy(isLoading = false) }
            }
        } catch (cancelled: CancellationException) {
            _catalog.update { it.copy(isLoading = false) }
            throw cancelled
        }
    }

    private suspend fun loadPage(libraryId: String, page: Int, append: Boolean) {
        _catalog.update {
            it.copy(
                isLoading = !append,
                isLoadingMore = append,
                errorMessage = null,
            )
        }
        try {
            val result = coordinator.books(libraryId, page)
            result.onSuccess { response ->
                _catalog.update { current ->
                    current.copy(
                        books = if (append) current.books + response.items else response.items,
                        nextPage = response.nextPage,
                        isLoading = false,
                        isLoadingMore = false,
                    )
                }
            }.onFailure { error ->
                showError(error)
                _catalog.update { it.copy(isLoading = false, isLoadingMore = false) }
            }
        } catch (cancelled: CancellationException) {
            _catalog.update { it.copy(isLoading = false, isLoadingMore = false) }
            throw cancelled
        }
    }

    private fun showError(error: Throwable?) {
        _catalog.update { it.copy(errorMessage = error.toUserMessage()) }
    }

    private fun Throwable?.toUserMessage(): String = when (this) {
        is NotAuthenticatedException -> "Your Audiobookshelf session expired. Reconnect in Settings."
        is RemoteHttpException -> when (statusCode) {
            401, 403 -> "Audiobookshelf rejected this account or permission."
            404 -> "Audiobookshelf could not find that library."
            else -> "Audiobookshelf returned an HTTP $statusCode error."
        }
        is RemoteSecurityException -> "The server returned an unsafe media address."
        is RemoteUnsupportedPlaybackException -> "This audiobook cannot be played directly by the server."
        is IOException -> "Could not reach Audiobookshelf. Check the address and network path."
        else -> "Audiobookshelf request failed. Try again."
    }.take(180)

    companion object {
        val factory = appViewModelFactory { RemoteLibraryViewModel(it) }
    }
}
