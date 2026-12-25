package app.storywire.player.ui.records

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.model.Book
import app.storywire.model.records.HistorySession
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import app.storywire.playback.previewPosition
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.components.ShelfTabs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private data class HistoryRecordLookup(
    val recordBook: RecordBook? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val canRetry: Boolean = true,
)

private enum class HistoryTab(val label: String) {
    SAVED_POSITIONS("Saved positions"),
    SESSIONS("Sessions"),
}

/** Shows durable sessions for either a currently catalogued book or a retained record ID. */
@Composable
fun HistoryScreen(
    container: AppContainer,
    catalogBookId: String? = null,
    recordBookId: String? = null,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit = {},
    onRelinkRecord: (String) -> Unit = {},
) {
    val books by container.libraryRepository.observeBooks().collectAsStateWithLifecycle(emptyList())
    val catalogBook = catalogBookId?.let { id -> books.firstOrNull { it.id == id } }
    var lookup by remember(catalogBookId, recordBookId) {
        mutableStateOf(HistoryRecordLookup(loading = true))
    }
    var lookupAttempt by remember(catalogBookId, recordBookId) { mutableIntStateOf(0) }

    // Progress updates emit a new Book object; keying by ID keeps an open sheet and VM alive.
    LaunchedEffect(catalogBook?.id, recordBookId, lookupAttempt) {
        lookup = HistoryRecordLookup(loading = true)
        try {
            val record = when {
                catalogBook != null -> container.recordsRepository.attach(catalogBook)
                recordBookId != null -> container.recordsRepository.retainedBooks().firstOrNull { it.id == recordBookId }
                else -> null
            }
            lookup = if (record == null) {
                HistoryRecordLookup(error = "This history record is no longer available.", canRetry = false)
            } else {
                HistoryRecordLookup(recordBook = record)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            lookup = HistoryRecordLookup(error = error.message ?: "Could not load this history record")
        }
    }

    val record = lookup.recordBook
    val vm = remember(record?.id, catalogBook != null, record) {
        record?.let {
            HistoryViewModel(
                recordsRepository = container.recordsRepository,
                playbackController = object : HistoryPlaybackController {
                    override suspend fun restore(position: SavedPosition): Result<Unit> =
                        container.restoreHistoryPosition(checkNotNull(catalogBookId), position)

                    override suspend fun clearHistory(recordBookId: String): Result<Unit> =
                        propagateHistoryClear { container.playbackController.clearHistory(recordBookId) }

                    override fun isLoaded(recordBookId: String, catalogBookId: String?): Boolean =
                        container.playbackController.currentBookId() == (catalogBookId ?: recordBookId)
                },
                recordBookId = it.id,
                recordBook = it,
                isMediaAvailable = catalogBook != null && it.catalogBookId != null,
                backgroundDispatcher = Dispatchers.IO,
            )
        }
    }
    DisposableEffect(vm) { onDispose { vm?.close() } }

    when {
        lookup.loading -> HistoryLookupScaffold(onBack = onBack) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = "Loading listening history" })
            }
        }
        lookup.error != null -> HistoryLookupScaffold(onBack = onBack) {
            HistoryErrorPanel(
                message = lookup.error!!,
                onRetry = if (lookup.canRetry) ({ lookupAttempt += 1 }) else null,
                onBack = onBack,
            )
        }
        vm != null && record != null -> HistoryContent(
            container = container,
            vm = vm,
            recordBook = record,
            catalogBook = catalogBook,
            onBack = onBack,
            onOpenPlayer = onOpenPlayer,
            onRelinkRecord = onRelinkRecord,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryLookupScaffold(
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Listening history") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryContent(
    container: AppContainer,
    vm: HistoryViewModel,
    recordBook: RecordBook,
    catalogBook: Book?,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onRelinkRecord: (String) -> Unit,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val playbackState by container.playbackController.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var tabIndex by rememberSaveable(recordBook.id) { mutableIntStateOf(0) }
    val savedList = rememberLazyListState()
    val sessionsList = rememberLazyListState()
    val tab = HistoryTab.entries[tabIndex.coerceIn(0, HistoryTab.entries.lastIndex)]
    var selectedSessionId by rememberSaveable(recordBook.id) { mutableStateOf<String?>(null) }
    var showClearDialog by remember(recordBook.id) { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var previewKey by remember(recordBook.id) { mutableStateOf<String?>(null) }
    var previewPreparing by remember(recordBook.id) { mutableStateOf(false) }
    var previewRemainingMs by remember(recordBook.id) { mutableStateOf<Long?>(null) }
    var previewJob by remember(recordBook.id) { mutableStateOf<Job?>(null) }

    val title = catalogBook?.title ?: recordBook.title
    val author = catalogBook?.author ?: recordBook.author
    val quickPosition = remember(state.recentJumps) { historyQuickPosition(state) }
    val savedPositions = remember(state.sessions, state.summaryEvents, state.recentJumps) {
        historySavedPositions(state)
    }
    val selectedSession = selectedSessionId?.let { id -> state.sessions.firstOrNull { it.session.id == id } }
    val hasHistory = state.sessions.isNotEmpty() || state.recentJumps.isNotEmpty()
    val busyWithAction = state.isClearing || state.isRestoring
    val refreshEnabled = !state.isLoadingSessions && !state.isLoadingNavigation && !busyWithAction
    val canClear = hasHistory && !state.isLoadingSessions && !state.isLoadingNavigation && !busyWithAction

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        previewKey = null
        previewPreparing = false
        previewRemainingMs = null
    }

    fun startPreview(position: SavedPosition) {
        val key = historyPositionPreviewKey(position)
        if (previewKey == key && previewJob?.isActive == true) {
            stopPreview()
            return
        }
        stopPreview()
        val book = catalogBook
        if (book == null) {
            scope.launch { snackbarHostState.showSnackbar("Audio is unavailable.") }
            return
        }
        previewKey = key
        previewPreparing = true
        previewJob = scope.launch {
            try {
                if (vm.isCurrentBookLoaded() && container.playbackController.state.value.isPlaying) {
                    container.playbackController.pause()
                }
                val point = PositionResolver.resolve(position, recordBook.layout) as? PositionResolution.Resolved
                    ?: error("Preview unavailable")
                coroutineScope {
                    var ticker: Job? = null
                    previewPosition(
                        context = container.appContext,
                        book = book,
                        position = point,
                        offline = container.offlinePlaybackResolver,
                        remote = container.remoteConnectionRegistry.playbackResolver,
                        onPlaying = {
                            if (previewKey == key) {
                                previewPreparing = false
                                previewRemainingMs = HISTORY_PREVIEW_DURATION_MS
                            }
                            ticker = launch {
                                val startedAt = SystemClock.elapsedRealtime()
                                while (isActive) {
                                    val remaining = (HISTORY_PREVIEW_DURATION_MS - (SystemClock.elapsedRealtime() - startedAt))
                                        .coerceAtLeast(0L)
                                    if (previewKey == key) previewRemainingMs = remaining
                                    if (remaining == 0L) break
                                    delay(100L)
                                }
                            }
                        },
                    )
                    ticker?.cancel()
                }
                if (previewKey == key) {
                    previewKey = null
                    previewPreparing = false
                    previewRemainingMs = null
                    previewJob = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (previewKey == key) {
                    previewKey = null
                    previewPreparing = false
                    previewRemainingMs = null
                    previewJob = null
                    snackbarHostState.showSnackbar("Couldn't play this preview.")
                }
            }
        }
    }

    fun requestRestore(position: SavedPosition) {
        if (previewKey != null) container.playbackController.pause()
        stopPreview()
        scope.launch {
            vm.clearActionError()
            vm.restore(position).fold(
                onSuccess = { onOpenPlayer() },
                onFailure = { error ->
                    snackbarHostState.showSnackbar(
                        error.message?.takeIf { it.isNotBlank() } ?: "Couldn't open this position.",
                    )
                },
            )
        }
    }

    fun openSession(session: HistorySession) {
        stopPreview()
        vm.clearSessionError()
        selectedSessionId = session.id
        vm.ensureSessionLoaded(session.id)
    }

    LifecycleResumeEffect(recordBook.id) {
        onPauseOrDispose { stopPreview() }
    }

    LaunchedEffect(selectedSession?.session?.id, selectedSession?.eventsLoaded) {
        val session = selectedSession ?: return@LaunchedEffect
        if (!session.eventsLoaded) vm.ensureSessionLoaded(session.session.id)
    }
    LaunchedEffect(selectedSessionId, selectedSession, state.isLoadingSessions) {
        if (selectedSessionId != null && selectedSession == null && !state.isLoadingSessions) {
            selectedSessionId = null
        }
    }

    if (selectedSession != null) {
        HistorySessionDetailScreen(
            sessionId = selectedSession.session.id,
            state = state,
            catalogBook = catalogBook,
            recordBook = recordBook,
            snackbarHostState = snackbarHostState,
            previewKey = previewKey,
            previewPreparing = previewPreparing,
            previewRemainingMs = previewRemainingMs,
            isRestoring = state.isRestoring,
            onBack = {
                stopPreview()
                selectedSessionId = null
                vm.clearSessionError()
            },
            onLoadOlder = { vm.loadOlderEvents(selectedSession.session.id) },
            onPreview = ::startPreview,
            onGo = ::requestRestore,
        )
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Listening history") },
                    navigationIcon = {
                        IconButton(onClick = { stopPreview(); onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                stopPreview()
                                vm.refresh()
                            },
                            enabled = refreshEnabled,
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh listening history")
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "Clear history…",
                                            color = if (canClear) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        stopPreview()
                                        vm.clearActionError()
                                        showClearDialog = true
                                    },
                                    enabled = canClear,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = if (canClear) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                )
                            }
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CoverImage(catalogBook?.cover, title, Modifier.size(48.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        author?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (state.isRetained || state.isUnavailable) {
                    HistoryStatusBanner(
                        retained = state.isRetained,
                        onRelink = if (state.isRetained) ({ onRelinkRecord(recordBook.id) }) else null,
                    )
                }
                if (hasHistory && (state.isRefreshing || (state.isLoadingNavigation && !state.isLoadingSessions))) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    ShelfTabs(
                        options = HistoryTab.entries,
                        current = tab,
                        label = { it.label },
                        onSelect = {
                            if (it != tab) stopPreview()
                            tabIndex = it.ordinal
                        },
                    )
                }
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        HistoryTab.SAVED_POSITIONS -> SavedPositionsTab(
                            listState = savedList,
                            state = state,
                            quickPosition = quickPosition,
                            savedPositions = savedPositions,
                            catalogBook = catalogBook,
                            recordBook = recordBook,
                            isRestoring = state.isRestoring,
                            previewKey = previewKey,
                            previewPreparing = previewPreparing,
                            previewRemainingMs = previewRemainingMs,
                            onRetryRefresh = vm::refresh,
                            onRetryNavigation = vm::loadLatestNavigation,
                            onLoadMore = vm::loadMoreSessions,
                            onPreview = ::startPreview,
                            onGo = ::requestRestore,
                        )
                        HistoryTab.SESSIONS -> SessionsTab(
                            listState = sessionsList,
                            state = state,
                            catalogBook = catalogBook,
                            recordBook = recordBook,
                            onRetryRefresh = vm::refresh,
                            onLoadMore = vm::loadMoreSessions,
                            onOpenSession = ::openSession,
                        )
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        ClearHistoryDialog(
            bookTitle = title,
            bookIsPlaying = playbackState.isPlaying && vm.isCurrentBookLoaded(),
            isClearing = state.isClearing,
            errorMessage = state.actionError,
            onConfirm = {
                stopPreview()
                scope.launch {
                    if (vm.clear()) {
                        showClearDialog = false
                        snackbarHostState.showSnackbar("History cleared")
                    }
                }
            },
            onDismiss = {
                if (!state.isClearing) {
                    showClearDialog = false
                    vm.clearActionError()
                }
            },
        )
    }
}

@Composable
private fun SavedPositionsTab(
    listState: LazyListState,
    state: HistoryUiState,
    quickPosition: HistoryQuickPosition?,
    savedPositions: List<HistorySavedPosition>,
    catalogBook: Book?,
    recordBook: RecordBook,
    isRestoring: Boolean,
    previewKey: String?,
    previewPreparing: Boolean,
    previewRemainingMs: Long?,
    onRetryRefresh: () -> Unit,
    onRetryNavigation: () -> Unit,
    onLoadMore: () -> Unit,
    onPreview: (SavedPosition) -> Unit,
    onGo: (SavedPosition) -> Unit,
) {
    val initialLoading = state.sessions.isEmpty() && state.isLoadingSessions && !state.isRefreshing &&
        quickPosition == null && state.recentJumps.isEmpty()
    val fullError = state.sessions.isEmpty() && state.error != null && !state.isLoadingSessions &&
        quickPosition == null
    if (initialLoading) {
        HistoryLoading()
        return
    }
    if (fullError) {
        HistoryErrorPanel(message = state.error, onRetry = onRetryRefresh)
        return
    }

    fun formatPosition(position: SavedPosition): String =
        historyPositionLabel(position, catalogBook, recordBook.layout)
    val dayGroups = remember(savedPositions) { historyDayGroups(savedPositions) }
    fun location(position: SavedPosition): String =
        historyLocationLabel(position, catalogBook, recordBook.layout)

    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.navigationError?.let { error ->
            item(key = "navigation-error") {
                HistoryInlineError(error, "Retry", onRetryNavigation)
            }
        }
        state.error?.let { error ->
            item(key = "page-error") {
                HistoryInlineError(
                    message = error,
                    actionLabel = "Try again",
                    onAction = if (state.sessionsErrorFromRefresh) onRetryRefresh else onLoadMore,
                )
            }
        }
        quickPosition?.let { quick ->
            item(key = "previous-position") {
                val unavailableReason = historyQuickUnavailableReason(
                    position = quick.origin,
                    layout = recordBook.layout,
                    isRetained = state.isRetained,
                    isUnavailable = state.isUnavailable,
                )
                PreviousPositionCard(
                    quick = quick,
                    time = historyPositionTime(quick.origin, recordBook.layout),
                    formatPosition = ::formatPosition,
                    unavailableReason = unavailableReason,
                    isRestoring = isRestoring,
                    onGoBack = { onGo(quick.origin) },
                )
            }
        }
        if (savedPositions.isNotEmpty()) {
            for ((day, positions) in dayGroups) {
                item(key = "day:$day:${positions.first().event.id}") {
                    Text(day, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                items(
                    items = positions,
                    key = { item ->
                        "${item.session.id}:${item.event.id}:${item.isSessionStart}:${item.isNavigationOrigin}:" +
                            "${item.position.partId}:${item.position.offsetMs / 1000L}"
                    },
                ) { item ->
                    val enabled = !isRestoring && historyPositionUnavailableReason(
                        position = item.position,
                        layout = recordBook.layout,
                        isRetained = state.isRetained,
                        isUnavailable = state.isUnavailable || catalogBook == null,
                    ) == null
                    SavedPositionRow(
                        location = location(item.position),
                        time = historyPositionTime(item.position, recordBook.layout),
                        context = "${item.phrase} · ${historyRowTime(item.atMs, day)}",
                        preview = historyPreviewView(item.position, previewKey, previewPreparing, previewRemainingMs),
                        enabled = enabled,
                        onPreview = { onPreview(item.position) },
                        onGo = { onGo(item.position) },
                    )
                }
            }
        } else if (quickPosition == null) {
            item(key = "saved-positions-empty") {
                HistoryEmptyState(
                    title = "No saved positions yet",
                    hint = "Saved automatically while you listen.",
                )
            }
        }
        if (state.hasMoreSessions && !state.isRefreshing) {
            item(key = "saved-positions-paging") {
                HistoryPagingFooter(
                    isLoading = state.isLoadingSessions,
                    label = "Load older sessions",
                    loadingLabel = "Loading older sessions…",
                    onLoadOlder = onLoadMore,
                )
            }
        }
    }
}

@Composable
private fun SessionsTab(
    listState: LazyListState,
    state: HistoryUiState,
    catalogBook: Book?,
    recordBook: RecordBook,
    onRetryRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenSession: (HistorySession) -> Unit,
) {
    val initialLoading = state.sessions.isEmpty() && state.isLoadingSessions && !state.isRefreshing
    if (initialLoading) {
        HistoryLoading()
        return
    }
    if (state.sessions.isEmpty() && state.error != null && !state.isLoadingSessions) {
        HistoryErrorPanel(message = state.error, onRetry = onRetryRefresh)
        return
    }
    fun formatPosition(position: SavedPosition): String =
        historyPositionLabel(position, catalogBook, recordBook.layout)
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.error?.let { error ->
            item(key = "sessions-error") {
                HistoryInlineError(
                    message = error,
                    actionLabel = "Try again",
                    onAction = if (state.sessionsErrorFromRefresh) onRetryRefresh else onLoadMore,
                )
            }
        }
        if (state.sessions.isEmpty()) {
            if (state.error == null) {
                item(key = "sessions-empty") {
                    HistoryEmptyState(
                        title = "No sessions recorded",
                        hint = "Sessions appear here as you listen.",
                    )
                }
            }
        } else {
            items(state.sessions, key = { it.stableId }) { row ->
                SessionRow(
                    row = row,
                    positionSummary = historySessionPositionSummary(
                        row.startPosition?.let(::formatPosition),
                        row.lastPosition?.let(::formatPosition),
                    ),
                    onClick = { onOpenSession(row.session) },
                )
            }
        }
        if (state.hasMoreSessions && !state.isRefreshing) {
            item(key = "sessions-paging") {
                HistoryPagingFooter(
                    isLoading = state.isLoadingSessions,
                    label = "Load older sessions",
                    loadingLabel = "Loading older sessions…",
                    onLoadOlder = onLoadMore,
                )
            }
        }
    }
}

@Composable
private fun PreviousPositionCard(
    time: String,
    quick: HistoryQuickPosition,
    formatPosition: (SavedPosition) -> String,
    unavailableReason: String?,
    isRestoring: Boolean,
    onGoBack: () -> Unit,
) {
    val enabled = unavailableReason == null && !isRestoring
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Previous position",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    historyDateTimeShort(quick.event.atMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "${formatPosition(quick.origin)} → ${formatPosition(quick.destination)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrimaryAction(
                onClick = onGoBack,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isRestoring) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Going back…")
                } else {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Go back to $time")
                }
            }
            if (unavailableReason != null) {
                Text(
                    unavailableReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SavedPositionRow(
    location: String,
    time: String,
    context: String,
    preview: HistoryPreviewView,
    enabled: Boolean,
    onPreview: () -> Unit,
    onGo: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (preview.previewing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    location,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(time, style = MaterialTheme.typography.titleSmall)
                Text(
                    context,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (enabled) {
                HistoryPositionActions(
                    preview = preview,
                    enabled = enabled,
                    onPreview = onPreview,
                    onGo = onGo,
                )
            } else {
                Text(
                    "Unavailable",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SessionRow(
    row: HistorySessionRow,
    positionSummary: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(historySessionHeading(row), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (positionSummary == "No saved position") row.label else "${row.label} · $positionSummary",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryStatusBanner(
    retained: Boolean,
    onRelink: (() -> Unit)?,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    if (retained) "Book not in your library" else "Audio unavailable",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                if (retained) historyRetainedBannerBody() else historyUnavailableBannerBody(),
                style = MaterialTheme.typography.bodySmall,
            )
            if (retained && onRelink != null) {
                SecondaryAction(onClick = onRelink) {
                    Text("Relink book")
                }
            }
        }
    }
}

@Composable
internal fun HistoryInlineError(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onAction,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun HistoryLoading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            modifier = Modifier.semantics { contentDescription = "Loading listening history" },
        )
    }
}

@Composable
private fun HistoryErrorPanel(
    message: String,
    onRetry: (() -> Unit)?,
    onBack: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
        if (onRetry != null) {
            SecondaryAction(onClick = onRetry) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Try again")
            }
        }
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("Back") }
        }
    }
}

@Composable
private fun HistoryEmptyState(
    title: String,
    hint: String,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HistoryPagingFooter(
    isLoading: Boolean,
    label: String,
    loadingLabel: String,
    onLoadOlder: () -> Unit,
) {
    if (isLoading) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(loadingLabel, style = MaterialTheme.typography.bodyMedium)
        }
    } else {
        TextButton(
            onClick = onLoadOlder,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(label)
        }
    }
}
