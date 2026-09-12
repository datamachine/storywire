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
import androidx.compose.material3.TextField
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
import com.omnitome.model.records.PositionResolution
import com.omnitome.model.records.PositionResolver
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.SavedPosition
import java.text.DateFormat
import java.text.ParsePosition
import java.util.Date
import java.util.TimeZone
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
    var selected by remember { mutableStateOf<HistorySelection?>(null) }
    var findTimeSessionId by remember { mutableStateOf<String?>(null) }
    var findTimeInitial by remember { mutableStateOf(historyDate(System.currentTimeMillis())) }
    val title = catalogBook?.title ?: recordBook.title
    fun restoreAvailable(position: SavedPosition): Boolean =
        !state.isUnavailable && !state.isRetained &&
            PositionResolver.resolve(position, recordBook.layout) is PositionResolution.Resolved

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
                    Text("${candidate?.position?.let(::positionLabel) ?: "Position needs review"} · ${historyDate(navigation.atMs)}")
                    candidate?.let { safe ->
                        TextButton(
                            onClick = { selected = HistorySelection(safe.position, safe.label, navigation.atMs) },
                            enabled = !state.isUnavailable && !state.isRetained && !state.isClearing,
                            modifier = Modifier.semantics { contentDescription = "Review position before last navigation" },
                        ) { Text("Review position") }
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
                        onFindTime = {
                            findTimeSessionId = row.session.id
                            findTimeInitial = historyDate(state.summaryEvents[row.session.id]?.maxOfOrNull { it.atMs } ?: row.session.startedAtMs)
                        },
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
            restoreEnabled = restoreAvailable(selection.position) && !state.isClearing,
            onDismiss = { selected = null },
            onRestore = { position -> vm.restore(position).also { if (it.isSuccess) onOpenPlayer() } },
            onBookmark = vm::bookmark,
        )
    }
    findTimeSessionId?.let { sessionId ->
        HistoryFindTimeDialog(
            initial = findTimeInitial,
            onDismiss = { findTimeSessionId = null },
            onSubmit = { text ->
                val parsed = parseHistoryDate(text)
                if (parsed != null) {
                    vm.findRecordedTime(sessionId, parsed)
                    findTimeSessionId = null
                }
                parsed != null
            },
        )
    }
    state.timeLookup?.let { lookup ->
        if (lookup.isLoading) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Finding a recorded position…", Modifier.padding(12.dp))
            }
        } else if (lookup.error != null) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(lookup.error, Modifier.weight(1f))
                    TextButton(onClick = { findTimeSessionId = lookup.sessionId }) { Text("Retry") }
                    TextButton(onClick = vm::clearTimeLookup) { Text("Dismiss") }
                }
            }
        } else {
            val candidate = lookup.event?.let(::historyCandidate)
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Recorded position", style = MaterialTheme.typography.titleSmall)
                    Text(candidate?.let { "Saved at ${historyDate(it.event.atMs)} · ${positionLabel(it.position)}" } ?: "No saved position at or before this time")
                    candidate?.let { safe ->
                        TextButton(onClick = { selected = HistorySelection(safe.position, "Recorded position at ${historyDate(safe.event.atMs)}", safe.event.atMs); vm.clearTimeLookup() }, enabled = !state.isUnavailable && !state.isRetained) { Text("Review position") }
                    }
                    TextButton(onClick = vm::clearTimeLookup) { Text("Dismiss") }
                }
            }
        }
    }
}

private data class HistorySelection(val position: SavedPosition, val label: String, val atMs: Long = 0L)

@Composable
private fun HistorySessionCard(
    row: HistorySessionRow,
    onExpand: () -> Unit,
    onLoadMore: () -> Unit,
    onFindTime: () -> Unit,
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
                TextButton(onClick = onFindTime, modifier = Modifier.semantics { contentDescription = "Find a recorded time in this session" }) { Text("Find a recorded time") }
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
                HistoryTimelineItemRow(item, expandedCheckpointIds, onCheckpointExpanded, onSelect)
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
    onSelect: (SavedPosition, String) -> Unit,
) {
    when (item) {
        is HistoryEventItem -> HistoryEventRow(item.event, item.event.id in expandedIds, onExpanded, onSelect)
        is HistoryPauseResumeGroup -> {
            val expanded = item.stableId in expandedIds
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
                Text("Pause/resume activity · ${item.events.size} events", style = MaterialTheme.typography.bodyMedium)
                Text("${historyDate(item.events.last().atMs)} – ${historyDate(item.events.first().atMs)} · ${positionLabel(historyCandidate(item.events.first())?.position ?: item.events.first().origin)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onExpanded(item.stableId, !expanded) }, modifier = Modifier.semantics { contentDescription = if (expanded) "Collapse pause and resume activity" else "Expand pause and resume activity" }) { Text(if (expanded) "Hide activity" else "Show activity") }
                if (expanded) item.events.forEach { event -> HistoryEventRow(event, false, onExpanded, onSelect) }
                if (item.mayContinue) Text("May continue in older events", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        is HistoryCheckpointGroup -> {
            val expanded = item.stableId in expandedIds
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) {
                Text("Saved positions · ${item.events.size} points", style = MaterialTheme.typography.bodyMedium)
                Text("${historyDate(item.events.last().atMs)} – ${historyDate(item.events.first().atMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { onExpanded(item.stableId, !expanded) }, modifier = Modifier.semantics { contentDescription = if (expanded) "Collapse saved positions" else "Expand saved positions" }) { Text(if (expanded) "Hide saved positions" else "Show saved positions") }
                if (expanded) item.events.forEach { event -> HistoryEventRow(event, true, onExpanded, onSelect) }
                if (item.mayContinue) Text("May continue in older events", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HistoryFindTimeDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Boolean,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Find a recorded time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter local date and time (${TimeZone.getDefault().id}; ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(0))} format).")
                TextField(value = value, onValueChange = { value = it; invalid = false }, singleLine = true, isError = invalid, modifier = Modifier.fillMaxWidth())
                if (invalid) Text("Use the displayed date and time format.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { invalid = !onSubmit(value) }) { Text("Find") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
                    TextButton(onClick = { onSelect(origin, if (event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY) "Before ${event.kind.label().lowercase()}" else "Saved position") }, modifier = Modifier.semantics { contentDescription = "Select origin at ${positionLabel(origin)}" }) {
                        Text(if (event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY) "Before · ${positionLabel(origin)}" else "Saved · ${positionLabel(origin)}")
                    }
                }
                OutlinedButton(
                    onClick = { destination?.let { onSelect(it, "Completed destination of ${event.kind.label().lowercase()}") } },
                    enabled = destination != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION),
                    modifier = Modifier.semantics { contentDescription = if (destination != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION)) "Select completed destination" else "Destination unavailable" },
                ) { Text(if (destination != null && historyRestoreEnabled(event, HistoryPositionEndpoint.DESTINATION)) "After · ${positionLabel(destination)}" else "Destination unavailable") }
            }
        }
    }
}

private fun EventKind.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

private fun positionLabel(position: SavedPosition): String = "${position.partId} · ${formatTime(position.offsetMs)}"

private fun historyDate(atMs: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(atMs))

private fun parseHistoryDate(value: String): Long? {
    val formatter = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).apply { isLenient = false }
    val position = ParsePosition(0)
    val parsed = formatter.parse(value, position) ?: return null
    return parsed.time.takeIf { position.index == value.length }
}
