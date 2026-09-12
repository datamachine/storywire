package com.omnitome.app.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.omnitome.app.di.AppContainer
import com.omnitome.model.Book
import com.omnitome.model.records.EventKind
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.PositionResolution
import com.omnitome.model.records.PositionResolver
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.SavedPosition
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
    var lookupAttempt by remember(catalogBookId, recordBookId) { mutableStateOf(0) }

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
                        container.playbackController.restore(position)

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
            vm != null -> HistoryContent(vm, record!!, catalogBook, onOpenPlayer, contentModifier)
        }
    }
}

@Composable
private fun HistoryError(modifier: Modifier, message: String, onRetry: () -> Unit) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = onRetry) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Try again")
        }
    }
}

@Composable
private fun HistoryContent(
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
    fun displayPosition(position: SavedPosition): String =
        historyPositionLabel(position, catalogBook, recordBook.layout)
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

    Column(modifier) {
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
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { confirmClear = true }, modifier = Modifier.semantics { contentDescription = "Clear history for $title" }) {
                Icon(Icons.Filled.Delete, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Clear")
            }
        }
        Text("Recent sessions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        state.latestNavigation?.let { navigation ->
            val candidate = historyCandidate(navigation)
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (navigation.kind == EventKind.RECOVERY) "Before the last restore${if (navigation.status == com.omnitome.model.records.OperationStatus.COMPLETED) "" else " attempt"}" else
                            "Before the last jump${if (navigation.status == com.omnitome.model.records.OperationStatus.COMPLETED) "" else " attempt"}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text("${candidate?.position?.let(::displayPosition) ?: "Position needs review"} · ${historyDate(navigation.atMs)}")
                    candidate?.let { safe ->
                        TextButton(
                            onClick = { restoreImmediately(safe.position) },
                            enabled = restoreAvailable(safe.position),
                            modifier = Modifier.semantics { contentDescription = if (restoreAvailable(safe.position)) "Restore position before last navigation" else "Restore unavailable" },
                        ) { Text("Restore position") }
                    }
                    if (state.isUnavailable || state.isRetained) {
                        Text("Playback and restore are unavailable until this book is relinked.", style = MaterialTheme.typography.bodySmall)
                    }
                }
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
        when {
            state.isLoadingSessions && state.sessions.isEmpty() && state.latestNavigation == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.error != null && state.sessions.isEmpty() -> HistoryError(Modifier.fillMaxSize(), state.error!!, vm::refresh)
            state.sessions.isEmpty() && state.latestNavigation == null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("No listening history yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.sessions, key = { it.stableId }) { row ->
                    HistorySessionCard(
                        row = row,
                        onExpand = { if (row.expanded) vm.setSessionExpanded(row.session.id, false) else vm.loadEvents(row.session.id) },
                        onLoadMore = { vm.loadOlderEvents(row.session.id) },
                        expandedCheckpointIds = state.expandedCheckpointIds,
                        onCheckpointExpanded = vm::setCheckpointExpanded,
                        onRestore = ::restoreImmediately,
                        canRestore = ::restoreAvailable,
                        formatPosition = ::displayPosition,
                    )
                    HorizontalDivider()
                }
                if (state.hasMoreSessions) item {
                    TextButton(onClick = vm::loadMoreSessions, enabled = !state.isLoadingSessions, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.isLoadingSessions) "Loading…" else "Load older sessions")
                    }
                }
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
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(historyDate(row.session.startedAtMs), style = MaterialTheme.typography.titleSmall)
                Text(row.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    historySessionPositionSummary(
                        row.startPosition?.let(formatPosition),
                        row.lastPosition?.let(formatPosition),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onExpand, modifier = Modifier.semantics { contentDescription = if (row.expanded) "Collapse session details" else "Expand session details" }) {
                Icon(if (row.expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(if (row.expanded) "Hide details" else "Expand details")
            }
        }
        if (row.expanded) {
            if (row.events.isEmpty() && !row.eventsLoaded) Text("Loading events…", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
            groupHistoryEvents(row.events, row.hasMoreEvents).forEach { item ->
                HistoryTimelineItemRow(item, expandedCheckpointIds, onCheckpointExpanded, onRestore, canRestore, formatPosition)
            }
            if (row.hasMoreEvents) TextButton(onClick = onLoadMore, modifier = Modifier.fillMaxWidth()) { Text("Load more events") }
        }
    }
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
    when (item) {
        is HistoryEventItem -> HistoryEventRow(item.event, item.event.id in expandedIds, onExpanded, onRestore, canRestore, formatPosition)
        is HistoryPauseResumeGroup -> {
            val expanded = item.stableId in expandedIds
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
                Text("Pause/resume activity · ${item.events.size} events", style = MaterialTheme.typography.bodyMedium)
                Text("${historyDate(item.events.last().atMs)} – ${historyDate(item.events.first().atMs)} · ${formatPosition(historyCandidate(item.events.first())?.position ?: item.events.first().origin)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onExpanded(item.stableId, !expanded) }, modifier = Modifier.semantics { contentDescription = if (expanded) "Collapse pause and resume activity" else "Expand pause and resume activity" }) { Text(if (expanded) "Hide activity" else "Show activity") }
                if (expanded) item.events.forEach { event -> HistoryEventRow(event, false, onExpanded, onRestore, canRestore, formatPosition) }
                if (item.mayContinue) Text("May continue in older events", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is HistoryCheckpointGroup -> {
            val expanded = item.stableId in expandedIds
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
                Text("Saved positions · ${item.events.size} points", style = MaterialTheme.typography.bodyMedium)
                Text("${historyDate(item.events.last().atMs)} – ${historyDate(item.events.first().atMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onExpanded(item.stableId, !expanded) }, modifier = Modifier.semantics { contentDescription = if (expanded) "Collapse saved positions" else "Expand saved positions" }) { Text(if (expanded) "Hide saved positions" else "Show saved positions") }
                if (expanded) item.events.forEach { event -> HistoryEventRow(event, true, onExpanded, onRestore, canRestore, formatPosition) }
                if (item.mayContinue) Text("May continue in older events", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HistoryEventRow(
    event: HistoryEvent,
    checkpointExpanded: Boolean,
    onCheckpointExpanded: (String, Boolean) -> Unit,
    onRestore: (SavedPosition) -> Unit,
    canRestore: (SavedPosition) -> Boolean,
    formatPosition: (SavedPosition) -> String,
) {
    val origin = selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN)
    val destination = selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION)
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
        Text("${event.kind.label()} · ${historyDate(event.atMs)}", style = MaterialTheme.typography.bodyMedium)
        Text(
            when (event.status) {
                com.omnitome.model.records.OperationStatus.COMPLETED -> "Recorded"
                com.omnitome.model.records.OperationStatus.PENDING -> "Outcome not recorded"
                else -> event.status.name.lowercase().replaceFirstChar { it.uppercase() }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        event.reason?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (event.kind == EventKind.CHECKPOINT) {
            TextButton(
                onClick = { onCheckpointExpanded(event.id, !checkpointExpanded) },
                modifier = Modifier.semantics { contentDescription = if (checkpointExpanded) "Collapse checkpoint details" else "Expand checkpoint details" },
            ) {
                Icon(if (checkpointExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(if (checkpointExpanded) "Hide checkpoint" else "Expand checkpoint")
            }
        }
        if (event.kind != EventKind.CHECKPOINT || checkpointExpanded) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (origin != null) {
                    val originEnabled = canRestore(origin)
                    TextButton(onClick = { onRestore(origin) }, enabled = originEnabled, modifier = Modifier.semantics { contentDescription = if (originEnabled) "Restore origin at ${formatPosition(origin)}" else "Restore unavailable" }) {
                        Text(if (event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY) "Before · ${formatPosition(origin)}" else "Saved · ${formatPosition(origin)}")
                    }
                }
                val destinationPosition = destination
                val destinationAvailable = destinationPosition != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION)
                val destinationEnabled = destinationPosition?.let { destinationAvailable && canRestore(it) } == true
                val destinationLabel = destinationPosition?.let(formatPosition)
                OutlinedButton(
                    onClick = { destinationPosition?.let(onRestore) },
                    enabled = destinationEnabled,
                    modifier = Modifier.semantics { contentDescription = if (destinationEnabled && destinationLabel != null) "Restore completed destination at $destinationLabel" else "Destination unavailable" },
                ) { Text(if (destinationAvailable && destinationLabel != null) "After · $destinationLabel" else "Destination unavailable") }
            }
        }
    }
}

private fun EventKind.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

private fun historyDate(atMs: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(atMs))
