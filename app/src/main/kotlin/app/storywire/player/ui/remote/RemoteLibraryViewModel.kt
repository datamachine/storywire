package app.storywire.player.ui.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.RemoteConnectionState
import app.storywire.player.di.RemoteConnectionAuthState
import app.storywire.player.di.RemoteConnectionStatus
import app.storywire.player.di.appViewModelFactory
import app.storywire.data.local.IndexedRemoteLibrary
import app.storywire.data.local.IndexedSourceBook
import app.storywire.data.local.RemoteLibraryIndex
import app.storywire.data.remote.NotAuthenticatedException
import app.storywire.data.remote.RemoteHttpException
import app.storywire.data.remote.RemoteSecurityException
import app.storywire.data.remote.RemoteUnsupportedPlaybackException
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceIdentity
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemoteLibraryUiLibrary(
    val key: RemoteLibraryKey,
    val name: String,
    val connectionName: String,
    val enabled: Boolean,
) {
    /** Compatibility for the legacy picker; callers requiring identity must use [key]. */
    val id: String get() = key.libraryId
}

data class RemoteLibraryUiState(
    val connections: List<RemoteConnectionStatus> = emptyList(),
    val libraries: List<RemoteLibraryUiLibrary> = emptyList(),
    val filter: RemoteBrowseFilter = RemoteBrowseFilter.All,
    val indexedBooks: List<IndexedSourceBook> = emptyList(),
    val books: List<SourceBookSummary> = emptyList(),
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val nextOffset: Int = 0,
    val lastSyncedAtMs: Long? = null,
    val isStale: Boolean = false,
    val neverSynced: Boolean = false,
    val hasCachedLibraries: Boolean = false,
    val syncStatuses: Map<RemoteLibraryKey, RemoteLibrarySyncStatus> = emptyMap(),
    val preparedIds: Set<String> = emptySet(),
    val coverUris: Map<String, String> = emptyMap(),
    val coverLoadingIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    val syncErrorMessage: String? = null,
) {
    /** Derived from [filter], rather than a separately mutable selected library. */
    val selectedLibraryId: String? get() = (filter as? RemoteBrowseFilter.Library)?.key?.libraryId
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class RemoteLibraryViewModel(
    private val gateway: RemoteCatalogGateway,
    private val index: RemoteLibraryIndex,
    private val syncer: RemoteLibraryIndexSyncer,
    private val observePreparedIds: () -> Flow<Set<String>>,
    private val syncCoordinator: RemoteLibrarySyncCoordinator = RemoteLibrarySyncCoordinator(index, syncer),
) : ViewModel() {
    private val _catalog = MutableStateFlow(RemoteLibraryUiState())
    private val selectedFilter = MutableStateFlow<RemoteBrowseFilter>(RemoteBrowseFilter.All)
    private val query = MutableStateFlow("")
    private val offset = MutableStateFlow(0)
    private val discoveryInFlight = mutableSetOf<String>()
    private val discoveredConnections = mutableSetOf<String>()
    private val cachedLibraries = MutableStateFlow<List<IndexedRemoteLibrary>>(emptyList())
    private var enabledKeys = emptySet<RemoteLibraryKey>()

    val catalog: StateFlow<RemoteLibraryUiState> = _catalog.asStateFlow()
    val connection: StateFlow<RemoteConnectionState> = gateway.connections

    init {
        viewModelScope.launch {
            index.observeCachedLibraries().collect { cached ->
                cachedLibraries.value = cached
                val state = gateway.connections.value
                val libraries = mergeLibraries(state, cached)
                val validFilter = selectedFilter.value.takeIf { it.isValidAgainst(state.connections, libraries) }
                    ?: RemoteBrowseFilter.All
                if (validFilter != selectedFilter.value) selectedFilter.value = validFilter
                _catalog.update { it.copy(connections = state.connections, libraries = libraries, filter = validFilter) }
                updateSyncSummary(validFilter, libraries)
            }
        }
        viewModelScope.launch {
            index.observeHasCachedLibraries().collect { hasCached ->
                _catalog.update { it.copy(hasCachedLibraries = hasCached) }
            }
        }
        viewModelScope.launch {
            gateway.connections.collectLatest { state ->
                state.connections
                    .filter { it.authState == RemoteConnectionAuthState.CONNECTED }
                    .filter { it.config.connectionId !in discoveredConnections }
                    .filter { discoveryInFlight.add(it.config.connectionId) }
                    .forEach { status ->
                        discover(status.config.connectionId)
                    }
                val libraries = mergeLibraries(state, cachedLibraries.value)
                val validFilter = selectedFilter.value.takeIf { filter -> filter.isValidAgainst(state.connections, libraries) }
                    ?: RemoteBrowseFilter.All
                if (validFilter != selectedFilter.value) selectedFilter.value = validFilter
                val nextEnabled = libraries.filter(RemoteLibraryUiLibrary::enabled).map(RemoteLibraryUiLibrary::key).toSet()
                (enabledKeys - nextEnabled).forEach { key -> viewModelScope.launch { syncCoordinator.invalidate(key) } }
                enabledKeys = nextEnabled
                _catalog.update {
                    it.copy(
                        connections = state.connections,
                        libraries = libraries,
                        filter = validFilter,
                        errorMessage = state.errorMessage ?: it.errorMessage,
                    )
                }
                updateSyncSummary(validFilter, libraries)
                // Room is a projection of discovery; configuration remains the enabled authority.
                state.connections.forEach { status ->
                    status.discoveredLibraries.forEach { library ->
                        index.replaceLibraryMetadata(
                            SourceAccount(status.config.connectionId, status.config.userId),
                            library,
                            status.config.displayName,
                            library.id in status.config.enabledLibraryIds,
                        )
                    }
                }
                refreshLibraries(keysFor(validFilter, libraries), force = false)
            }
        }
        viewModelScope.launch {
            combine(
                selectedFilter,
                query.map(String::trim).debounce(SEARCH_DEBOUNCE_MS).distinctUntilChanged(),
                offset,
            ) { filter, search, pageOffset -> Triple(filter, search, pageOffset) }
                .flatMapLatest { (filter, search, pageOffset) ->
                    index.observe(filter, search, offset = pageOffset, limit = PAGE_SIZE).map { pageOffset to it }
                }
                .collect { (pageOffset, rows) ->
                    _catalog.update { current ->
                        val combined = if (pageOffset == 0) rows else (current.indexedBooks + rows)
                            .distinctBy { it.summary.ref }
                        current.copy(
                            indexedBooks = combined,
                            books = combined.map(IndexedSourceBook::summary),
                            hasMore = rows.size == PAGE_SIZE,
                            isLoadingMore = false,
                            nextOffset = combined.size,
                        )
                    }
                }
        }
        viewModelScope.launch {
            observePreparedIds().collect { ids -> _catalog.update { it.copy(preparedIds = ids) } }
        }
        viewModelScope.launch {
            syncCoordinator.statuses.collect { statuses ->
                _catalog.update {
                    val failures = statuses.values.filterIsInstance<RemoteLibrarySyncStatus.Failed>()
                    it.copy(
                        syncStatuses = statuses,
                        isSyncing = statuses.values.any { status -> status is RemoteLibrarySyncStatus.Refreshing },
                        syncErrorMessage = failures.firstOrNull()?.error?.toUserMessage(),
                    )
                }
            }
        }
    }

    fun setSearchQuery(value: String) {
        offset.value = 0
        query.value = value
        _catalog.update { it.copy(searchQuery = value) }
    }

    fun selectFilter(filter: RemoteBrowseFilter) {
        offset.value = 0
        selectedFilter.value = filter
        _catalog.update { it.copy(filter = filter, errorMessage = null) }
        viewModelScope.launch { updateSyncSummary(filter, _catalog.value.libraries) }
    }

    fun selectLibrary(key: RemoteLibraryKey) = selectFilter(RemoteBrowseFilter.Library(key))

    /** Retained only for the old single-library picker until it is replaced by the source UI. */
    fun selectLibrary(libraryId: String) {
        _catalog.value.libraries.firstOrNull { it.id == libraryId }?.let { selectLibrary(it.key) }
    }

    fun refresh() = refreshLibraries(keysFor(selectedFilter.value, _catalog.value.libraries), force = true)

    fun loadNextPage() {
        val state = _catalog.value
        if (state.isLoadingMore || !state.hasMore) return
        _catalog.update { it.copy(isLoadingMore = true) }
        offset.value = state.nextOffset
    }

    suspend fun openBook(summary: SourceBookSummary): Result<String> {
        val id = SourceIdentity.bookId(summary.ref)
        if (id in catalog.value.preparedIds) return Result.success(id)
        return gateway.prepareBook(summary.ref).map { it.id }
    }

    fun openingError(error: Throwable): String = when {
        !connection.value.isConnected -> "Connect to your server to open this title for the first time. Check Remote sources in Settings."
        else -> error.toUserMessage()
    }

    fun loadCover(summary: SourceBookSummary) {
        val id = SourceIdentity.bookId(summary.ref)
        if (id in _catalog.value.coverUris || id in _catalog.value.coverLoadingIds) return
        _catalog.update { it.copy(coverLoadingIds = it.coverLoadingIds + id) }
        viewModelScope.launch {
            gateway.cover(summary.ref).onSuccess { uri ->
                _catalog.update { current -> current.copy(coverLoadingIds = current.coverLoadingIds - id, coverUris = uri?.let { current.coverUris + (id to it) } ?: current.coverUris) }
            }.onFailure { _catalog.update { it.copy(coverLoadingIds = it.coverLoadingIds - id) } }
        }
    }

    fun clearError() = _catalog.update { it.copy(errorMessage = null, syncErrorMessage = null) }

    private fun refreshLibraries(keys: Set<RemoteLibraryKey>, force: Boolean) {
        if (force) {
            connection.value.connections
                .filter { it.authState == RemoteConnectionAuthState.CONNECTED && it.config.connectionId !in discoveredConnections }
                .forEach { discover(it.config.connectionId) }
        }
        if (keys.isEmpty()) return
        viewModelScope.launch {
            syncCoordinator.refresh(keys, force).onFailure { error ->
                if (error !is CancellationException) _catalog.update { it.copy(syncErrorMessage = error.toUserMessage()) }
            }
            updateSyncSummary(selectedFilter.value, _catalog.value.libraries)
        }
    }

    private suspend fun updateSyncSummary(
        filter: RemoteBrowseFilter,
        libraries: List<RemoteLibraryUiLibrary>,
    ) {
        val keys = keysFor(filter, libraries)
        val timestamps = keys.mapNotNull { key ->
            try {
                index.lastSuccessAtMs(key.account, key.libraryId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
        }
        val staleCutoff = System.currentTimeMillis() - STALE_AFTER_MS
        _catalog.update {
            it.copy(
                lastSyncedAtMs = timestamps.minOrNull(),
                isStale = timestamps.any { timestamp -> timestamp < staleCutoff },
                neverSynced = keys.isNotEmpty() && timestamps.size < keys.size,
            )
        }
    }

    private fun discover(connectionId: String) {
        viewModelScope.launch {
            gateway.libraries(connectionId).onSuccess {
                discoveredConnections += connectionId
            }.also {
                discoveryInFlight -= connectionId
            }
        }
    }

    private fun keysFor(filter: RemoteBrowseFilter, libraries: List<RemoteLibraryUiLibrary>): Set<RemoteLibraryKey> = when (filter) {
        RemoteBrowseFilter.All -> libraries.filter(RemoteLibraryUiLibrary::enabled).map(RemoteLibraryUiLibrary::key).toSet()
        is RemoteBrowseFilter.Connection -> libraries.filter { it.enabled && it.key.account.connectionId == filter.connectionId }
            .map(RemoteLibraryUiLibrary::key).toSet()
        is RemoteBrowseFilter.Library -> libraries.filter { it.enabled && it.key == filter.key }.map(RemoteLibraryUiLibrary::key).toSet()
    }

    private fun mergeLibraries(
        state: RemoteConnectionState,
        cached: List<IndexedRemoteLibrary>,
    ): List<RemoteLibraryUiLibrary> {
        val statuses = state.connections.associateBy { it.config.connectionId to it.config.userId }
        val merged = linkedMapOf<RemoteLibraryKey, RemoteLibraryUiLibrary>()
        cached.forEach { library ->
            val status = statuses[library.key.account.connectionId to library.key.account.userId]
            merged[library.key] = RemoteLibraryUiLibrary(
                key = library.key,
                name = library.name,
                connectionName = status?.config?.displayName ?: library.connectionName,
                enabled = status?.let { library.key.libraryId in it.config.enabledLibraryIds } ?: library.enabled,
            )
        }
        state.connections.forEach { status ->
            val account = SourceAccount(status.config.connectionId, status.config.userId)
            status.discoveredLibraries.forEach { library ->
                val key = RemoteLibraryKey(account, library.id)
                merged[key] = RemoteLibraryUiLibrary(
                    key = key,
                    name = library.name,
                    connectionName = status.config.displayName,
                    enabled = library.id in status.config.enabledLibraryIds,
                )
            }
        }
        return merged.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.connectionName + "\u0000" + it.name })
    }

    private fun RemoteBrowseFilter.isValidAgainst(
        connections: List<RemoteConnectionStatus>,
        libraries: List<RemoteLibraryUiLibrary>,
    ): Boolean = when (this) {
        RemoteBrowseFilter.All -> true
        is RemoteBrowseFilter.Connection -> connections.any { it.config.connectionId == connectionId }
        is RemoteBrowseFilter.Library -> libraries.any { it.key == key && it.enabled }
    }

    private fun Throwable?.toUserMessage(): String = when (this) {
        is NotAuthenticatedException -> "Your remote session expired. Reconnect in Settings."
        is RemoteHttpException -> when (statusCode) {
            401, 403 -> "The remote server rejected this account or permission."
            404 -> "The remote server could not find that library."
            else -> "The remote server returned an HTTP $statusCode error."
        }
        is RemoteSecurityException -> "The server returned an unsafe media address."
        is RemoteUnsupportedPlaybackException -> "This title cannot be played directly by the server."
        is IOException -> "Could not reach the remote server. Check the address and network path."
        else -> "Remote request failed. Try again."
    }.take(180)

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 250L
        private const val STALE_AFTER_MS = 24L * 60L * 60L * 1_000L
        const val PAGE_SIZE = 60

        val factory = appViewModelFactory { container ->
            RemoteLibraryViewModel(
                gateway = container.remoteCatalogGateway,
                index = container.remoteLibraryIndex,
                syncer = container.remoteLibraryIndexSyncer,
                observePreparedIds = { container.libraryRepository.observeSourceBookIds() },
                syncCoordinator = container.remoteLibrarySyncCoordinator,
            )
        }
    }
}
