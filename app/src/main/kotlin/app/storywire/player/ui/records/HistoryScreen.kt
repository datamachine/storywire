package app.storywire.player.ui.records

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
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.model.Book
import app.storywire.model.records.HistorySession
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.components.PrimaryAction
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.components.ShelfTabs
import app.storywire.player.ui.formatTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    val tab = HistoryTab.entries[tabIndex.coerceIn(0, HistoryTab.entries.lastIndex)]
    var selectedSessionId by rememberSaveable(recordBook.id) { mutableStateOf<String?>(null) }
    var selectedPosition by remember(recordBook.id) { mutableStateOf<HistoryPositionSelection?>(null) }
    var showClearDialog by remember(recordBook.id) { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var cardError by remember(recordBook.id) { mutableStateOf<String?>(null) }
    var sheetError by remember(recordBook.id) { mutableStateOf<String?>(null) }

    val title = catalogBook?.title ?: recordBook.title
    val author = catalogBook?.author ?: recordBook.author
    val quickPosition = remember(state.recentJumps) { historyQuickPosition(state) }
    val savedPositions = remember(state.sessions, state.summaryEvents, state.events, state.recentJumps) {
        historySavedPositions(state)
    }
    val selectedSession = selectedSessionId?.let { id -> state.sessions.firstOrNull { it.session.id == id } }
    val hasHistory = state.sessions.isNotEmpty() || state.recentJumps.isNotEmpty()
    val busyWithAction = state.isClearing || state.isRestoring
    val refreshEnabled = !state.isLoadingSessions && !state.isLoadingNavigation && !busyWithAction
    val canClear = hasHistory && !state.isLoadingSessions && !state.isLoadingNavigation && !busyWithAction

    fun formatPosition(position: SavedPosition): String =
        historyPositionLabel(position, catalogBook, recordBook.layout)

    fun openPosition(selection: HistoryPositionSelection) {
        vm.clearActionError()
        sheetError = null
        cardError = null
        selectedPosition = selection
    }

    fun openSession(session: HistorySession) {
        selectedPosition = null
        sheetError = null
        vm.clearSessionError()
        selectedSessionId = session.id
        vm.ensureSessionLoaded(session.id)
    }

    fun requestRestore(position: SavedPosition, fromSheet: Boolean) {
        scope.launch {
            if (fromSheet) sheetError = null else cardError = null
            vm.clearActionError()
            val result = vm.restore(position)
            result.fold(
                onSuccess = {
                    if (fromSheet) selectedPosition = null
                    onOpenPlayer()
                },
                onFailure = { error ->
                    val message = error.message?.takeIf { it.isNotBlank() } ?: "Couldn't open this position."
                    if (fromSheet) sheetError = message else cardError = message
                },
            )
        }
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
            onBack = {
                selectedSessionId = null
                vm.clearSessionError()
            },
            onLoadOlder = { vm.loadOlderEvents(selectedSession.session.id) },
            onOpenPosition = ::openPosition,
        )
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Listening history") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                cardError = null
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
                                        vm.clearActionError()
                                        cardError = null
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
                        onSelect = { tabIndex = it.ordinal },
                    )
                }
                Box(Modifier.weight(1f)) {
                    when (tab) {
                        HistoryTab.SAVED_POSITIONS -> SavedPositionsTab(
                            state = state,
                            quickPosition = quickPosition,
                            savedPositions = savedPositions,
                            catalogBook = catalogBook,
                            recordBook = recordBook,
                            isRestoring = state.isRestoring,
                            cardError = cardError,
                            onRetryRefresh = {
                                cardError = null
                                vm.refresh()
                            },
                            onRetryNavigation = vm::loadLatestNavigation,
                            onLoadMore = vm::loadMoreSessions,
                            onGoBack = { position -> requestRestore(position, fromSheet = false) },
                            onOpenPosition = ::openPosition,
                        )
                        HistoryTab.SESSIONS -> SessionsTab(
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

    val selection = selectedPosition
    if (selection != null) {
        SavedPositionSheet(
            container = container,
            catalogBook = catalogBook,
            layout = recordBook.layout,
            selection = selection,
            isRetained = state.isRetained,
            isUnavailable = state.isUnavailable,
            isClearing = state.isClearing,
            isRestoring = state.isRestoring,
            restoreError = sheetError,
            onGoTo = { position -> requestRestore(position, fromSheet = true) },
            onViewSession = if (selection.showViewSession) {
                {
                    selectedPosition = null
                    sheetError = null
                    vm.clearSessionError()
                    tabIndex = HistoryTab.SESSIONS.ordinal
                    selectedSessionId = selection.session.id
                    vm.ensureSessionLoaded(selection.session.id)
                }
            } else {
                null
            },
            onDismiss = {
                if (!state.isRestoring) {
                    selectedPosition = null
                    sheetError = null
                    vm.clearActionError()
                }
            },
        )
    }

    if (showClearDialog) {
        ClearHistoryDialog(
            bookTitle = title,
            bookIsPlaying = playbackState.isPlaying && vm.isCurrentBookLoaded(),
            isClearing = state.isClearing,
            errorMessage = state.actionError,
            onConfirm = {
                scope.launch {
                    if (vm.clear()) {
                        showClearDialog = false
                        cardError = null
                        sheetError = null
                        selectedPosition = null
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
    state: HistoryUiState,
    quickPosition: HistoryQuickPosition?,
    savedPositions: List<HistorySavedPosition>,
    catalogBook: Book?,
    recordBook: RecordBook,
    isRestoring: Boolean,
    cardError: String?,
    onRetryRefresh: () -> Unit,
    onRetryNavigation: () -> Unit,
    onLoadMore: () -> Unit,
    onGoBack: (SavedPosition) -> Unit,
    onOpenPosition: (HistoryPositionSelection) -> Unit,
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
    fun location(position: SavedPosition): String =
        historyLocationLabel(position, catalogBook, recordBook.layout)

    LazyColumn(
        Modifier.fillMaxSize(),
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
                    formatPosition = ::formatPosition,
                    unavailableReason = unavailableReason,
                    isRestoring = isRestoring,
                    error = cardError,
                    onGoBack = { onGoBack(quick.origin) },
                )
            }
        }
        if (savedPositions.isNotEmpty()) {
            item(key = "saved-positions-heading") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Saved positions", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Tap a position to preview it or go there.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(
                items = savedPositions,
                key = { item ->
                    "${item.session.id}:${item.event.id}:${item.isSessionStart}:${item.isNavigationOrigin}:" +
                        "${item.position.partId}:${item.position.offsetMs / 1000L}"
                },
            ) { item ->
                val context = buildString {
                    append(item.phrase)
                    append(" · ")
                    append(historyDateTime(item.atMs))
                    if (item.session.interrupted && item.isLatestForSession) append(" · Interrupted session")
                }
                SavedPositionRow(
                    location = location(item.position),
                    time = formatTime(item.position.offsetMs),
                    context = context,
                    onClick = {
                        onOpenPosition(
                            HistoryPositionSelection(
                                position = item.position,
                                event = item.event,
                                session = item.session,
                                phrase = item.phrase,
                                showViewSession = true,
                            ),
                        )
                    },
                )
            }
        } else if (quickPosition == null) {
            item(key = "saved-positions-empty") {
                HistoryEmptyState(
                    title = "No saved positions yet",
                    hint = "Positions are saved automatically while you listen.",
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
                        hint = "Listening sessions and position changes appear here.",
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
    quick: HistoryQuickPosition,
    formatPosition: (SavedPosition) -> String,
    unavailableReason: String?,
    isRestoring: Boolean,
    error: String?,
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Previous position", style = MaterialTheme.typography.titleMedium)
                Text(
                    historyDateTime(quick.event.atMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "You moved from ${formatPosition(quick.origin)} to ${formatPosition(quick.destination)}.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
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
                    Text("Go back to ${formatTime(quick.origin.offsetMs)}")
                }
            }
            Text(
                unavailableReason ?: "Opens the player paused.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (error != null) {
                HistoryInlineError(error, "Try again", onGoBack)
            }
        }
    }
}

@Composable
private fun SavedPositionRow(
    location: String,
    time: String,
    context: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        location,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(time, style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    context,
                    style = MaterialTheme.typography.bodySmall,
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
                Text(historySessionTimeRange(row.session), style = MaterialTheme.typography.titleMedium)
                Text(
                    row.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(positionSummary, style = MaterialTheme.typography.bodyMedium)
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
