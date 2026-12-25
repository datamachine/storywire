package app.storywire.player.ui.records

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.storywire.model.Book
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition

private class PositionActionContext(
    val catalogBook: Book?,
    val layout: MediaLayout,
    val isRetained: Boolean,
    val isUnavailable: Boolean,
    val isRestoring: Boolean,
    val previewKey: String?,
    val previewPreparing: Boolean,
    val previewRemainingMs: Long?,
    val onPreview: (SavedPosition) -> Unit,
    val onGo: (SavedPosition) -> Unit,
) {
    fun location(position: SavedPosition): String =
        historyPositionLabel(position, catalogBook, layout)

    fun isEnabled(position: SavedPosition): Boolean =
        !isRestoring && historyPositionUnavailableReason(
            position = position,
            layout = layout,
            isRetained = isRetained,
            isUnavailable = isUnavailable || catalogBook == null,
        ) == null

    fun preview(position: SavedPosition): HistoryPreviewView =
        historyPreviewView(position, previewKey, previewPreparing, previewRemainingMs)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistorySessionDetailScreen(
    sessionId: String,
    state: HistoryUiState,
    catalogBook: Book?,
    recordBook: RecordBook,
    snackbarHostState: SnackbarHostState,
    previewKey: String?,
    previewPreparing: Boolean,
    previewRemainingMs: Long?,
    isRestoring: Boolean,
    onBack: () -> Unit,
    onLoadOlder: () -> Unit,
    onPreview: (SavedPosition) -> Unit,
    onGo: (SavedPosition) -> Unit,
) {
    BackHandler(onBack = onBack)
    val row = state.sessions.firstOrNull { it.session.id == sessionId }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Session") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .consumeWindowInsets(innerPadding)
        if (row == null) {
            Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This session is no longer available.", style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = onBack) { Text("Back") }
            }
        } else {
            val actions = PositionActionContext(
                catalogBook = catalogBook,
                layout = recordBook.layout,
                isRetained = state.isRetained,
                isUnavailable = state.isUnavailable,
                isRestoring = isRestoring,
                previewKey = previewKey,
                previewPreparing = previewPreparing,
                previewRemainingMs = previewRemainingMs,
                onPreview = onPreview,
                onGo = onGo,
            )
            SessionDetailContent(
                row = row,
                state = state,
                actions = actions,
                onLoadOlder = onLoadOlder,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun SessionDetailContent(
    row: HistorySessionRow,
    state: HistoryUiState,
    actions: PositionActionContext,
    onLoadOlder: () -> Unit,
    modifier: Modifier,
) {
    val session = row.session
    val isLoading = session.id in state.loadingSessionIds
    val groups = remember(row.events, row.hasMoreEvents) {
        groupHistoryEvents(row.events, row.hasMoreEvents)
    }
    var expandedGroups by remember(session.id) { mutableStateOf(emptySet<String>()) }
    val start = row.startPosition?.let { historyPositionLabel(it, actions.catalogBook, actions.layout) }
    val last = row.lastPosition?.let { historyPositionLabel(it, actions.catalogBook, actions.layout) }

    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            val summary = historySessionPositionSummary(start, last)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    historySessionHeading(row),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (summary == "No saved position") historySessionLabel(session) else "${historySessionLabel(session)} · $summary",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.eventError != null) {
            item {
                HistoryInlineError(
                    message = state.eventError,
                    actionLabel = "Try again",
                    onAction = onLoadOlder,
                )
            }
        }
        when {
            !row.eventsLoaded && (isLoading || state.eventError == null) -> item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.semantics { contentDescription = "Loading session events" },
                    )
                }
            }
            !row.eventsLoaded -> Unit
            groups.isEmpty() -> item {
                Text(
                    "No events recorded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> items(groups, key = { it.stableId }) { item ->
                val expanded = item.stableId in expandedGroups
                HistoryTimelineItemRow(
                    item = item,
                    expanded = expanded,
                    actions = actions,
                    onToggleGroup = {
                        expandedGroups = if (expanded) expandedGroups - item.stableId else expandedGroups + item.stableId
                    },
                )
                if (item != groups.last()) HorizontalDivider()
            }
        }
        if (row.eventsLoaded && row.hasMoreEvents) {
            item {
                if (isLoading) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Loading older events…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    TextButton(onClick = onLoadOlder, modifier = Modifier.fillMaxWidth()) {
                        Text("Load older events")
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryTimelineItemRow(
    item: HistoryTimelineItem,
    expanded: Boolean,
    actions: PositionActionContext,
    onToggleGroup: () -> Unit,
) {
    when (item) {
        is HistoryEventItem -> HistoryEventRow(event = item.event, actions = actions)
        is HistoryPauseResumeGroup -> {
            val label = "Paused and resumed ${item.events.size} times"
            val candidate = item.events.firstNotNullOfOrNull { historyCandidate(it) }
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GroupDisclosure(
                    title = label,
                    timestampRange = historyEventTimeRange(item.events),
                    positionSummary = candidate?.position?.let(actions::location),
                    expanded = expanded,
                    mayContinue = item.mayContinue,
                    onToggle = onToggleGroup,
                )
                candidate?.let {
                    PositionActionRow(label = "At", position = it.position, actions = actions)
                }
                if (expanded) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item.events.forEach { event ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(historyDateTimeShort(event.atMs), style = MaterialTheme.typography.bodySmall)
                                Text(
                                    historyEventPhrase(event),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        is HistoryCheckpointGroup -> {
            val label = "Auto-saved ${item.events.size} times"
            val newest = item.events.firstOrNull()?.let { historyCandidate(it) }
            val oldest = item.events.lastOrNull()?.let { historyCandidate(it) }
            val summary = historySessionPositionSummary(
                oldest?.position?.let(actions::location),
                newest?.position?.let(actions::location),
            )
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                GroupDisclosure(
                    title = label,
                    timestampRange = historyEventTimeRange(item.events),
                    positionSummary = summary,
                    expanded = expanded,
                    mayContinue = item.mayContinue,
                    onToggle = onToggleGroup,
                )
                if (expanded) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item.events.forEach { event ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                HistoryCaption(historyDateTimeShort(event.atMs))
                                historyCandidate(event)?.let { candidate ->
                                    PositionActionRow(label = "At", position = candidate.position, actions = actions)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupDisclosure(
    title: String,
    timestampRange: String,
    positionSummary: String?,
    expanded: Boolean,
    mayContinue: Boolean,
    onToggle: () -> Unit,
) {
    val action = if (expanded) "Collapse $title" else "Expand $title"
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = action, onClick = onToggle)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (positionSummary != null && positionSummary != "No saved position") {
                Text(
                    positionSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HistoryCaption(
                if (mayContinue) "$timestampRange · May continue in older events" else timestampRange,
            )
        }
        Icon(
            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = action,
        )
    }
}

@Composable
private fun HistoryEventRow(
    event: HistoryEvent,
    actions: PositionActionContext,
) {
    val navigation = event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(8.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    historyEventPhrase(event),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                HistoryCaption(historyDateTimeShort(event.atMs))
            }
            historyEventReasonLabel(event.reason)?.let { HistoryCaption(it) }
            historyEventStatusLabel(event.status)?.let { HistoryCaption(it) }
            if (navigation) {
                val origin = selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN)
                val destination = selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION)
                origin?.let { PositionActionRow(label = "From", position = it, actions = actions) }
                if (destination != null) {
                    if (origin == null || !sameDisplayedPosition(origin, destination)) {
                        PositionActionRow(label = "To", position = destination, actions = actions)
                    }
                } else {
                    HistoryCaption("Destination not recorded")
                }
            } else {
                historyCandidate(event)?.let { candidate ->
                    PositionActionRow(label = "At", position = candidate.position, actions = actions)
                }
            }
        }
    }
}

@Composable
private fun PositionActionRow(
    label: String,
    position: SavedPosition,
    actions: PositionActionContext,
) {
    val enabled = actions.isEnabled(position)
    val preview = actions.preview(position)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "$label · ${actions.location(position)}",
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                preview.previewing -> MaterialTheme.colorScheme.primary
                enabled -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.weight(1f),
        )
        if (enabled) {
            HistoryPositionActions(
                preview = preview,
                enabled = true,
                onPreview = { actions.onPreview(position) },
                onGo = { actions.onGo(position) },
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

@Composable
private fun HistoryCaption(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun sameDisplayedPosition(a: SavedPosition?, b: SavedPosition?): Boolean =
    a != null && b != null && a.partId == b.partId && a.offsetMs / 1000L == b.offsetMs / 1000L
