package app.storywire.player.ui.records

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.components.CoverImage
import app.storywire.player.ui.components.SecondaryAction
import app.storywire.player.ui.formatTime
import app.storywire.model.Book
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private data class HistoryRecordLookup(
    val recordBook: RecordBook? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** Shows durable sessions for either a currently catalogued book or a retained record ID. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    container: AppContainer,
    catalogBookId: String? = null,
    recordBookId: String? = null,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit = {},
) {
    val books by container.libraryRepository.observeBooks().collectAsStateWithLifecycle(emptyList())
    val catalogBook = catalogBookId?.let { id -> books.firstOrNull { it.id == id } }
    var lookup by remember(catalogBookId, recordBookId) {
        mutableStateOf(HistoryRecordLookup(loading = true))
    }
    var lookupAttempt by remember(catalogBookId, recordBookId) { mutableIntStateOf(0) }

    LaunchedEffect(catalogBook, recordBookId, lookupAttempt) {
        lookup = HistoryRecordLookup(loading = true)
        try {
            val record = when {
                catalogBook != null -> container.recordsRepository.attach(catalogBook)
                recordBookId != null -> container.recordsRepository.retainedBooks().firstOrNull { it.id == recordBookId }
                else -> null
            }
            lookup = if (record == null) {
                HistoryRecordLookup(error = "This history record is no longer available.")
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
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding)
        when {
            lookup.loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.semantics { contentDescription = "Loading history" })
            }
            lookup.error != null -> HistoryError(contentModifier, lookup.error!!, onRetry = {
                lookupAttempt += 1
            })
            vm != null -> HistoryContent(container, vm, record!!, catalogBook, onOpenPlayer, contentModifier)
        }
    }
}

@Composable
private fun HistoryError(modifier: Modifier, message: String, onRetry: () -> Unit) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
        SecondaryAction(onClick = onRetry) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Try again")
        }
    }
}

@Composable
private fun HistoryContent(
    container: AppContainer,
    vm: HistoryViewModel,
    recordBook: RecordBook,
    catalogBook: Book?,
    onOpenPlayer: () -> Unit,
    modifier: Modifier,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    val title = catalogBook?.title ?: recordBook.title
    val places = remember(state.sessions, state.summaryEvents) { historyPlaces(state) }
    var showDetails by rememberSaveable(recordBook.id) { mutableStateOf(false) }
    val jumps = state.recentJumps.filter { it.isUndoableJump() }
    val showShortcuts = (places.isNotEmpty() || jumps.isNotEmpty()) && !state.isRetained && !state.isUnavailable
    val details = showDetails || !showShortcuts
    var moreJumps by rememberSaveable(recordBook.id) { mutableStateOf(false) }
    fun jumpTime(position: SavedPosition): String = if (recordBook.layout.parts.size == 1) {
        formatTime(position.offsetMs)
    } else {
        historyPositionLabel(position, catalogBook, recordBook.layout)
    }
    fun displayPosition(position: SavedPosition): String =
        historyPositionLabel(position, catalogBook, recordBook.layout)
    fun placeContext(position: SavedPosition): String? {
        val location = historyLocationLabel(position, catalogBook, recordBook.layout)
        return location.takeUnless { recordBook.layout.parts.size == 1 && it == "Part 1" }
    }
    fun restoreAvailable(position: SavedPosition): Boolean =
        !state.isUnavailable && !state.isRetained &&
            !state.isRestoring && !state.isClearing &&
            PositionResolver.resolve(position, recordBook.layout) is PositionResolution.Resolved
    fun restoreImmediately(position: SavedPosition) {
        scope.launch {
            restoreHistoryPositionImmediately(
                position = position,
                restoreEnabled = restoreAvailable(position),
                restore = vm::restore,
                onRestored = onOpenPlayer,
            )
        }
    }

    var preview by remember(recordBook.id) { mutableStateOf(false) }
    val candidates = (jumps.map { HistoryPlace(it.origin, it.atMs, "Before jump") } + places)
        .filter { restoreAvailable(it.position) }
        .sortedByDescending { it.atMs }
        .distinctBy { it.position.partId to it.position.offsetMs / 1000 }
    if (preview && catalogBook != null && candidates.isNotEmpty()) {
        PreviewPlaces(container, catalogBook, recordBook.layout, candidates, ::displayPosition, ::restoreImmediately) {
            preview = false
        }
    }

    LazyColumn(
        modifier,
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column {
                if (state.isRetained || state.isUnavailable) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            if (state.isRetained) {
                                "This record is retained for inspection. Playback and restore are unavailable until the book is relinked."
                            } else {
                                "Playback is unavailable. History remains available to inspect."
                            },
                            Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CoverImage(catalogBook?.cover, title, Modifier.size(56.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        (catalogBook?.author ?: recordBook.author)?.let { HistoryCaption(it) }
                    }
                }
                state.actionError?.let {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text(it, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                state.navigationError?.let { error ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(error, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = vm::loadLatestNavigation) { Text("Retry") }
                        }
                    }
                }
                historyPagingErrorMessage(state)?.let { error ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(error, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = vm::loadMoreSessions) { Text("Retry") }
                        }
                    }
                }
            }
        }
        if (!details) {
            val jump = jumps.firstOrNull()
            if (jump != null) {
                item {
                    LastJumpCard(jump, ::jumpTime, restoreAvailable(jump.origin)) {
                        restoreImmediately(jump.origin)
                    }
                }
                if (jumps.size > 1) item {
                    TextButton(onClick = { moreJumps = !moreJumps }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (moreJumps) "Hide earlier jumps" else "Show earlier jumps")
                        Icon(if (moreJumps) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                    }
                }
                if (moreJumps) items(jumps.drop(1), key = { it.id }) { earlier ->
                    RestoreRow(
                        "Before ${historyDate(earlier.atMs)}", earlier.origin, restoreAvailable(earlier.origin),
                        ::jumpTime, ::restoreImmediately,
                    )
                }
            } else if (places.isNotEmpty()) item {
                val latest = places.first()
                LastPlaceCard(latest, placeContext(latest.position), restoreAvailable(latest.position)) {
                    restoreImmediately(latest.position)
                }
            }
            if (catalogBook != null && candidates.isNotEmpty()) item {
                SecondaryAction(onClick = { preview = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text("Preview saved positions")
                }
            }
            val alternatives = if (jump == null) places.drop(1) else places.filterNot {
                it.position.partId == jump.origin.partId && it.position.offsetMs / 1000 == jump.origin.offsetMs / 1000
            }
            if (alternatives.isNotEmpty()) item {
                Text("Saved positions", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
            }
            items(alternatives.take(3)) { place ->
                val enabled = restoreAvailable(place.position)
                Surface(
                    onClick = { restoreImmediately(place.position) },
                    enabled = enabled,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (place == places.first()) "Where you left off" else place.label, style = MaterialTheme.typography.titleSmall)
                            HistoryCaption(historyDate(place.atMs))
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            placeContext(place.position)?.let { HistoryCaption(it) }
                            Text(
                                if (enabled) "Go to ${formatTime(place.position.offsetMs)}" else "Unavailable",
                                color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                    }
                }
            }
        }
        if (showShortcuts) item {
            TextButton(onClick = { showDetails = !showDetails }, modifier = Modifier.fillMaxWidth()) {
                Icon(if (details) Icons.Filled.Restore else Icons.Filled.History, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (details) "Back to saved places" else "View full history")
            }
        }
        if (state.sessions.isEmpty()) item {
            when {
                state.isLoadingSessions -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                state.error != null -> HistoryError(Modifier.fillMaxWidth(), state.error!!, vm::refresh)
                state.latestNavigation == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    HistoryCaption("No listening history yet.")
                }
            }
        }
        if (details) items(state.sessions, key = { it.stableId }) { row ->
            HistorySessionCard(
                row = row,
                onExpand = { vm.toggleSession(row.session.id) },
                onLoadMore = { vm.loadOlderEvents(row.session.id) },
                expandedCheckpointIds = state.expandedCheckpointIds,
                onCheckpointExpanded = vm::setCheckpointExpanded,
                onRestore = ::restoreImmediately,
                canRestore = ::restoreAvailable,
                formatPosition = ::displayPosition,
            )
        }
        if (details && state.hasMoreSessions) item {
            TextButton(onClick = vm::loadMoreSessions, enabled = !state.isLoadingSessions, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.isLoadingSessions) "Loading…" else "Load older sessions")
            }
        }
        if (details && (state.sessions.isNotEmpty() || state.latestNavigation != null)) item {
            TextButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text("Clear history", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear listening history?") },
            text = { Text("This removes listening sessions and history events for this book. Bookmarks and the current resume position are preserved.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; scope.launch { vm.clear() } }) { Text("Clear history") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LastJumpCard(
    jump: HistoryEvent,
    formatPosition: (SavedPosition) -> String,
    enabled: Boolean,
    onUndo: () -> Unit,
) {
    val destination = jump.actual ?: return
    val origin = formatPosition(jump.origin)
    val title = when (jump.reason) {
        "restore" -> "Last restore"
        "undo" -> "Last undo"
        else -> "Last jump"
    }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                HistoryCaption(historyDate(jump.atMs))
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("From $origin", style = MaterialTheme.typography.titleLarge)
                Text("To ${formatPosition(destination)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                onClick = onUndo,
                enabled = enabled,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (enabled) "Return to ${formatTime(jump.origin.offsetMs)}" else "Position unavailable")
            }
        }
    }
}

@Composable
private fun LastPlaceCard(place: HistoryPlace, location: String?, enabled: Boolean, onJump: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Where you left off", style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(formatTime(place.position.offsetMs), style = MaterialTheme.typography.headlineLarge)
                location?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                HistoryCaption("${place.label} · ${historyDate(place.atMs)}")
            }
            Button(
                onClick = onJump,
                enabled = enabled,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.Restore, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (enabled) "Go to ${formatTime(place.position.offsetMs)}" else "Position unavailable")
            }
        }
    }
}

@Composable
private fun HistorySessionCard(
    row: HistorySessionRow,
    onExpand: () -> Unit,
    onLoadMore: () -> Unit,
    expandedCheckpointIds: Set<String>,
    onCheckpointExpanded: (String, Boolean) -> Unit,
    onRestore: (SavedPosition) -> Unit,
    canRestore: (SavedPosition) -> Boolean,
    formatPosition: (SavedPosition) -> String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Disclosure(row.expanded, "session details", onExpand) {
                Text(historyDate(row.session.startedAtMs), style = MaterialTheme.typography.titleMedium)
                HistoryCaption(row.label)
                val start = row.startPosition?.let(formatPosition)
                val last = row.lastPosition?.let(formatPosition)
                if (start != null || last != null) {
                    Text(historySessionPositionSummary(start, last), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (row.expanded) {
                if (row.events.isEmpty() && !row.eventsLoaded) {
                    Text("Loading events…", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                }
                groupHistoryEvents(row.events, row.hasMoreEvents).forEach { item ->
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    HistoryTimelineItemRow(item, expandedCheckpointIds, onCheckpointExpanded, onRestore, canRestore, formatPosition)
                }
                if (row.hasMoreEvents) TextButton(onClick = onLoadMore, modifier = Modifier.fillMaxWidth()) {
                    Text("Load more events")
                }
            }
        }
    }
}

@Composable
private fun Disclosure(expanded: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val action = if (expanded) "Collapse $label" else "Expand $label"
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = action)
    }
}

@Composable
private fun HistoryCaption(label: String) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HistoryTimelineItemRow(
    item: HistoryTimelineItem,
    expandedIds: Set<String>,
    onExpanded: (String, Boolean) -> Unit,
    onRestore: (SavedPosition) -> Unit,
    canRestore: (SavedPosition) -> Boolean,
    formatPosition: (SavedPosition) -> String,
) {
    if (item is HistoryEventItem) {
        val event = item.event
        if (event.kind == EventKind.CHECKPOINT) {
            val expanded = event.id in expandedIds
            Disclosure(expanded, "checkpoint details", { onExpanded(event.id, !expanded) }) {
                Text("Checkpoint", style = MaterialTheme.typography.titleSmall)
                HistoryCaption(historyDate(event.atMs))
            }
            if (!expanded) return
        }
        HistoryEventRow(event, onRestore, canRestore, formatPosition)
        return
    }
    val checkpoints = item is HistoryCheckpointGroup
    val label = if (checkpoints) "saved positions" else "pause and resume activity"
    val expanded = item.stableId in expandedIds
    val mayContinue = when (item) {
        is HistoryPauseResumeGroup -> item.mayContinue
        is HistoryCheckpointGroup -> item.mayContinue
        else -> false
    }
    val first = Date(item.events.last().atMs)
    val last = Date(item.events.first().atMs)
    val day = DateFormat.getDateInstance(DateFormat.MEDIUM)
    val sameDay = day.format(first) == day.format(last)
    val time = DateFormat.getTimeInstance(DateFormat.MEDIUM)
    val timestamp = if (sameDay) time else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
    Disclosure(expanded, label, { onExpanded(item.stableId, !expanded) }) {
        val title = if (checkpoints) "Saved positions" else "Pause and resume"
        Text("$title · ${item.events.size}", style = MaterialTheme.typography.titleSmall)
        val prefix = if (sameDay) "${day.format(first)} · " else ""
        HistoryCaption("$prefix${timestamp.format(first)} – ${timestamp.format(last)}")
        if (!checkpoints) historyCandidate(item.events.first())?.let { HistoryCaption(formatPosition(it.position)) }
        if (mayContinue) HistoryCaption("May continue in older events")
    }
    if (expanded) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item.events.forEach { event ->
                val saved = historyCandidate(event)?.position
                if (checkpoints && saved != null && event.reason.isNullOrBlank() &&
                    (event.actual == null || event.actual == event.origin)
                ) {
                    RestoreRow(timestamp.format(Date(event.atMs)), saved, canRestore(saved), formatPosition, onRestore)
                } else {
                    HistoryEventRow(event, onRestore, canRestore, formatPosition, grouped = true)
                }
            }
        }
    }
}

@Composable
private fun HistoryEventRow(
    event: HistoryEvent,
    onRestore: (SavedPosition) -> Unit,
    canRestore: (SavedPosition) -> Boolean,
    formatPosition: (SavedPosition) -> String,
    grouped: Boolean = false,
) {
    val origin = selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN)
    val destination = selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION)
    val navigation = event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY
    val padding = if (grouped) 0.dp else 16.dp
    Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (grouped || event.kind != EventKind.CHECKPOINT) {
            Text(event.kind.label(), style = MaterialTheme.typography.titleSmall)
            HistoryCaption(historyDate(event.atMs))
        }
        event.reason?.trim()?.takeIf { it.isNotBlank() && it != "user" }?.let { reason ->
            HistoryCaption(if (reason == "part") "Part selected" else reason.replace('_', ' ').replaceFirstChar { it.uppercase() })
        }
        when (event.status) {
            OperationStatus.COMPLETED -> Unit
            OperationStatus.PENDING -> HistoryCaption("Outcome not recorded")
            else -> HistoryCaption(event.status.name.lowercase().replaceFirstChar { it.uppercase() })
        }
        if (origin != null) {
            RestoreRow(if (navigation) "Before" else "Saved", origin, canRestore(origin), formatPosition, onRestore)
        }
        if (destination != null && destination != origin) {
            RestoreRow("After", destination, canRestore(destination), formatPosition, onRestore)
        } else if (navigation && destination == null) {
            HistoryCaption("Destination unavailable")
        }
    }
}

@Composable
private fun RestoreRow(
    label: String,
    position: SavedPosition,
    enabled: Boolean,
    formatPosition: (SavedPosition) -> String,
    onRestore: (SavedPosition) -> Unit,
) {
    val location = formatPosition(position)
    Surface(
        onClick = { onRestore(position) },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = if (enabled) "Restore $label at $location" else "Restore unavailable"
        },
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Filled.Restore,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
            Text("$label · $location", style = MaterialTheme.typography.labelLarge)
        }
    }
}

private fun EventKind.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

private fun historyDate(atMs: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(atMs))
