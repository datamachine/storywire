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
import androidx.compose.material3.Button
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
import com.omnitome.app.ui.formatTime
import com.omnitome.model.Book
import com.omnitome.model.records.EventKind
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.SavedPosition
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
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
    var selected by remember { mutableStateOf<HistorySelection?>(null) }
    val title = catalogBook?.title ?: recordBook.title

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
        state.actionError?.let {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(it, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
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
            state.isLoadingSessions && state.sessions.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.error != null && state.sessions.isEmpty() -> HistoryError(Modifier.fillMaxSize(), state.error!!, vm::refresh)
            state.sessions.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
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
                        onLoadMore = { vm.loadEvents(row.session.id) },
                        expandedCheckpointIds = state.expandedCheckpointIds,
                        onCheckpointExpanded = vm::setCheckpointExpanded,
                        onSelect = { position, label -> selected = HistorySelection(position, label) },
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
    selected?.let { selection ->
        RestorePositionSheet(
            position = selection.position,
            contextLabel = selection.label,
            restoreEnabled = !state.isUnavailable && !state.isRetained,
            onDismiss = { selected = null },
            onRestore = { position -> vm.restore(position).also { if (it.isSuccess) onOpenPlayer() } },
            onBookmark = vm::bookmark,
        )
    }
}

private data class HistorySelection(val position: SavedPosition, val label: String)

@Composable
private fun HistorySessionCard(
    row: HistorySessionRow,
    onExpand: () -> Unit,
    onLoadMore: () -> Unit,
    expandedCheckpointIds: Set<String>,
    onCheckpointExpanded: (String, Boolean) -> Unit,
    onSelect: (SavedPosition, String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(historyDate(row.session.startedAtMs), style = MaterialTheme.typography.titleSmall)
                Text(row.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "${row.startPosition?.let(::positionLabel) ?: "Start context loads when expanded"} · ${row.lastPosition?.let(::positionLabel) ?: "Last context loads when expanded"}",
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
            row.events.forEach { event ->
                HistoryEventRow(
                    event = event,
                    checkpointExpanded = event.id in expandedCheckpointIds,
                    onCheckpointExpanded = onCheckpointExpanded,
                    onSelect = onSelect,
                )
            }
            if (row.hasMoreEvents) TextButton(onClick = onLoadMore, modifier = Modifier.fillMaxWidth()) { Text("Load more events") }
        }
    }
}

@Composable
private fun HistoryEventRow(
    event: HistoryEvent,
    checkpointExpanded: Boolean,
    onCheckpointExpanded: (String, Boolean) -> Unit,
    onSelect: (SavedPosition, String) -> Unit,
) {
    val origin = selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN)
    val destination = selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION)
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
        Text("${event.kind.label()} · ${historyDate(event.atMs)}", style = MaterialTheme.typography.bodyMedium)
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
                    TextButton(onClick = { onSelect(origin, "Origin of ${event.kind.label().lowercase()}") }, modifier = Modifier.semantics { contentDescription = "Select origin at ${positionLabel(origin)}" }) {
                        Text("Origin · ${positionLabel(origin)}")
                    }
                }
                OutlinedButton(
                    onClick = { destination?.let { onSelect(it, "Completed destination of ${event.kind.label().lowercase()}") } },
                    enabled = destination != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION),
                    modifier = Modifier.semantics { contentDescription = if (destination != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION)) "Select completed destination" else "Destination unavailable" },
                ) { Text(if (destination != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION)) "Destination" else "Destination unavailable") }
            }
        }
    }
}

private fun EventKind.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

private fun positionLabel(position: SavedPosition): String = "${position.partId} · ${formatTime(position.offsetMs)}"

private fun historyDate(atMs: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(atMs))
