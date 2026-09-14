package com.omnitome.app.ui.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.appViewModelFactory
import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.data.remote.NotAuthenticatedException
import com.omnitome.data.remote.RemoteHttpException
import com.omnitome.data.remote.RemoteSecurityException
import com.omnitome.data.remote.RemoteUnsupportedPlaybackException
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceIdentity
import com.omnitome.model.source.SourceLibrary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemoteLibraryUiState(
    val libraries: List<SourceLibrary> = emptyList(),
    val selectedLibraryId: String? = null,
    val books: List<SourceBookSummary> = emptyList(),
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncedAtMs: Long? = null,
    val isStale: Boolean = false,
    val neverSynced: Boolean = false,
    val importingIds: Set<String> = emptySet(),
    val importedIds: Set<String> = emptySet(),
    val importErrors: Map<String, String> = emptyMap(),
    val coverUris: Map<String, String> = emptyMap(),
    val coverLoadingIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    val syncErrorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class RemoteLibraryViewModel(
    private val gateway: RemoteCatalogGateway,
    private val index: RemoteLibraryIndex,
    private val syncer: RemoteLibraryIndexSyncer,
    private val observeImportedIds: (String) -> Flow<Set<String>>,
) : ViewModel() {
    private val _catalog = MutableStateFlow(RemoteLibraryUiState())

    val catalog: StateFlow<RemoteLibraryUiState> = _catalog.asStateFlow()
    val connection: StateFlow<RemoteConnectionState> = gateway.connections

    private var loadedConnectionId: String? = null
    private var indexJob: Job? = null
    private var syncJob: Job? = null
    private var importedJob: Job? = null

    init {
        viewModelScope.launch {
            gateway.connections.collectLatest { state ->
                val status = state.connections.firstOrNull { it.authState == com.omnitome.app.di.RemoteConnectionAuthState.CONNECTED }
                val config = status?.config
                if (status == null || config == null) {
                    reset()
                } else if (loadedConnectionId != config.connectionId) {
                    loadedConnectionId = config.connectionId
                    _catalog.value = RemoteLibraryUiState()
                    loadLibraries(SourceAccount(config.connectionId, config.userId), config.enabledLibraryIds.firstOrNull())
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _catalog.update { it.copy(searchQuery = query) }
    }

    fun refresh() {
        val config = connection.value.connections.firstOrNull { it.authState == com.omnitome.app.di.RemoteConnectionAuthState.CONNECTED }?.config ?: return
        val libraryId = _catalog.value.selectedLibraryId
        if (libraryId == null) {
            viewModelScope.launch { loadLibraries(SourceAccount(config.connectionId, config.userId), config.enabledLibraryIds.firstOrNull()) }
            return
        }
        if (_catalog.value.isSyncing) return
        startSync(SourceAccount(config.connectionId, config.userId), libraryId)
    }

    fun selectLibrary(libraryId: String) {
        if (_catalog.value.isLoading) return
        val config = connection.value.connections.firstOrNull { it.authState == com.omnitome.app.di.RemoteConnectionAuthState.CONNECTED }?.config ?: return
        viewModelScope.launch {
            val account = SourceAccount(config.connectionId, config.userId)
            val result = gateway.setLibraryEnabled(RemoteLibraryKey(account, libraryId), true)
            if (result.isFailure) {
                showError(result.exceptionOrNull())
                return@launch
            }
            _catalog.update {
                it.copy(
                    selectedLibraryId = libraryId,
                    books = emptyList(),
                    searchQuery = "",
                    lastSyncedAtMs = null,
                    isStale = false,
                    neverSynced = true,
                    syncErrorMessage = null,
                    errorMessage = null,
                    importErrors = emptyMap(),
                    coverUris = emptyMap(),
                    coverLoadingIds = emptySet(),
                )
            }
            startIndex(account, libraryId)
        }
    }

    fun importBook(summary: SourceBookSummary) {
        val id = SourceIdentity.bookId(summary.ref)
        val state = _catalog.value
        if (id in state.importedIds || id in state.importingIds) return
        _catalog.update {
            it.copy(
                importingIds = it.importingIds + id,
                importErrors = it.importErrors - id,
                errorMessage = null,
            )
        }
        viewModelScope.launch {
            try {
                val result = gateway.importBook(summary.ref)
                result.onSuccess {
                    _catalog.update { current ->
                        current.copy(
                            importingIds = current.importingIds - id,
                            importedIds = current.importedIds + id,
                            importErrors = current.importErrors - id,
                        )
                    }
                }.onFailure { error ->
                    _catalog.update { current ->
                        current.copy(
                            importingIds = current.importingIds - id,
                            importErrors = current.importErrors + (id to error.toUserMessage()),
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                _catalog.update { current -> current.copy(importingIds = current.importingIds - id) }
                throw cancelled
            }
        }
    }

    fun loadCover(summary: SourceBookSummary) {
        val id = SourceIdentity.bookId(summary.ref)
        val state = _catalog.value
        if (id in state.coverUris || id in state.coverLoadingIds) return
        _catalog.update { it.copy(coverLoadingIds = it.coverLoadingIds + id) }
        viewModelScope.launch {
            gateway.cover(summary.ref)
                .onSuccess { uri ->
                    _catalog.update { current ->
                        current.copy(
                            coverLoadingIds = current.coverLoadingIds - id,
                            coverUris = uri?.let { current.coverUris + (id to it) } ?: current.coverUris,
                        )
                    }
                }
                .onFailure {
                    _catalog.update { current -> current.copy(coverLoadingIds = current.coverLoadingIds - id) }
                }
        }
    }

    fun clearError() {
        _catalog.update { it.copy(errorMessage = null, syncErrorMessage = null) }
    }

    private suspend fun loadLibraries(account: SourceAccount, preferredLibraryId: String?) {
        _catalog.update { it.copy(isLoading = true, errorMessage = null) }
        val result = gateway.libraries(account.connectionId)
        result.onSuccess { libraries ->
            val selected = preferredLibraryId?.takeIf { id -> libraries.any { it.id == id } }
                ?: libraries.firstOrNull()?.id
            _catalog.update { it.copy(libraries = libraries, selectedLibraryId = selected, isLoading = false) }
            if (selected != null) startIndex(account, selected)
        }.onFailure { error ->
            _catalog.update { it.copy(isLoading = false, errorMessage = error.toUserMessage()) }
        }
    }

    private fun startIndex(account: SourceAccount, libraryId: String) {
        indexJob?.cancel()
        syncJob?.cancel()
        importedJob?.cancel()
        indexJob = viewModelScope.launch {
            _catalog.map { it.searchQuery }
                .distinctUntilChanged()
                .debounce(SEARCH_DEBOUNCE_MS)
                .flatMapLatest { query ->
                    if (query.isBlank()) index.observeLibrary(account, libraryId)
                    else index.search(account, libraryId, query)
                }
                .collect { books -> _catalog.update { it.copy(books = books) } }
        }
        importedJob = viewModelScope.launch {
            observeImportedIds(account.connectionId).collect { ids ->
                _catalog.update { it.copy(importedIds = ids) }
            }
        }
        viewModelScope.launch {
            val lastSuccess = index.lastSuccessAtMs(account, libraryId)
            if (_catalog.value.selectedLibraryId != libraryId) return@launch
            val stale = syncer.isStale(lastSuccess)
            _catalog.update {
                it.copy(
                    lastSyncedAtMs = lastSuccess,
                    isStale = stale,
                    neverSynced = lastSuccess == null,
                )
            }
            if (stale) startSync(account, libraryId)
        }
    }

    private fun startSync(account: SourceAccount, libraryId: String) {
        if (syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            _catalog.update { it.copy(isSyncing = true, syncErrorMessage = null) }
            try {
                syncer.sync(account, libraryId)
                    .onSuccess { outcome ->
                        _catalog.update {
                            it.copy(
                                isSyncing = false,
                                lastSyncedAtMs = outcome.syncedAtMs,
                                isStale = false,
                                neverSynced = false,
                                syncErrorMessage = null,
                            )
                        }
                    }
                    .onFailure { error ->
                        _catalog.update { it.copy(isSyncing = false, syncErrorMessage = error.toUserMessage()) }
                    }
            } catch (cancelled: CancellationException) {
                _catalog.update { it.copy(isSyncing = false) }
                throw cancelled
            }
        }
    }

    private fun reset() {
        loadedConnectionId = null
        indexJob?.cancel()
        syncJob?.cancel()
        importedJob?.cancel()
        _catalog.value = RemoteLibraryUiState()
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
        private const val SEARCH_DEBOUNCE_MS = 250L

        val factory = appViewModelFactory { container ->
            RemoteLibraryViewModel(
                gateway = container.remoteCatalogGateway,
                index = container.remoteLibraryIndex,
                syncer = container.remoteLibraryIndexSyncer,
                observeImportedIds = { connectionId ->
                    container.libraryRepository.observeImportedSourceBookIds(connectionId)
                },
            )
        }
    }
}
