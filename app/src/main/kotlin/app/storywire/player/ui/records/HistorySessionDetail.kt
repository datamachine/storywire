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
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import app.storywire.model.records.HistorySession
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistorySessionDetailScreen(
    sessionId: String,
    state: HistoryUiState,
    catalogBook: Book?,
    recordBook: RecordBook,
    onBack: () -> Unit,
    onLoadOlder: () -> Unit,
    onOpenPosition: (HistoryPositionSelection) -> Unit,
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
            SessionDetailContent(
                row = row,
                state = state,
                catalogBook = catalogBook,
                layout = recordBook.layout,
                onLoadOlder = onLoadOlder,
                onOpenPosition = onOpenPosition,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun SessionDetailContent(
    row: HistorySessionRow,
    state: HistoryUiState,
    catalogBook: Book?,
    layout: MediaLayout,
    onLoadOlder: () -> Unit,
    onOpenPosition: (HistoryPositionSelection) -> Unit,
    modifier: Modifier,
) {
    val session = row.session
    val isLoading = session.id in state.loadingSessionIds
    val groups = remember(row.events, row.hasMoreEvents) {
        groupHistoryEvents(row.events, row.hasMoreEvents)
    }
    var expandedGroups by remember(session.id) { mutableStateOf(emptySet<String>()) }
    fun formatPosition(position: SavedPosition): String = historyPositionLabel(position, catalogBook, layout)
    val start = row.startPosition?.let(::formatPosition)
    val last = row.lastPosition?.let(::formatPosition)

    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            val summary = historySessionPositionSummary(start, last)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    historySessionTimeRange(session),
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
                    session = session,
                    catalogBook = catalogBook,
                    layout = layout,
                    onToggleGroup = {
                        expandedGroups = if (expanded) expandedGroups - item.stableId else expandedGroups + item.stableId
                    },
                    onOpenPosition = onOpenPosition,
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
    session: HistorySession,
    catalogBook: Book?,
    layout: MediaLayout,
    onToggleGroup: () -> Unit,
    onOpenPosition: (HistoryPositionSelection) -> Unit,
) {
    fun formatPosition(position: SavedPosition): String = historyPositionLabel(position, catalogBook, layout)
    fun selection(event: HistoryEvent, position: SavedPosition, phrase: String) = HistoryPositionSelection(
        position = position,
        event = event,
        session = session,
        phrase = phrase,
        showViewSession = false,
    )

    when (item) {
        is HistoryEventItem -> HistoryEventRow(
            event = item.event,
            formatPosition = ::formatPosition,
            selection = ::selection,
            onOpenPosition = onOpenPosition,
        )
        is HistoryPauseResumeGroup -> {
            val label = "Paused and resumed ${item.events.size} times"
            val candidate = item.events.firstNotNullOfOrNull { historyCandidate(it) }
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GroupDisclosure(
                    title = label,
                    timestampRange = historyEventTimeRange(item.events),
                    positionSummary = candidate?.position?.let(::formatPosition),
                    expanded = expanded,
                    mayContinue = item.mayContinue,
                    onToggle = onToggleGroup,
                )
                if (candidate != null) {
                    PositionPreviewLink(
                        label = "At",
                        location = formatPosition(candidate.position),
                        onClick = {
                            onOpenPosition(selection(candidate.event, candidate.position, label))
                        },
                    )
                }
                if (expanded) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                oldest?.position?.let(::formatPosition),
                newest?.position?.let(::formatPosition),
            )
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item.events.forEach { event ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(historyDateTimeShort(event.atMs), style = MaterialTheme.typography.bodySmall)
                                historyCandidate(event)?.let { candidate ->
                                    PositionPreviewLink(
                                        label = "At",
                                        location = formatPosition(candidate.position),
                                        onClick = {
                                            onOpenPosition(selection(event, candidate.position, "Auto-saved"))
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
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
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            HistoryCaption(timestampRange)
            positionSummary?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (mayContinue) HistoryCaption("May continue in older events.")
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
    formatPosition: (SavedPosition) -> String,
    selection: (HistoryEvent, SavedPosition, String) -> HistoryPositionSelection,
    onOpenPosition: (HistoryPositionSelection) -> Unit,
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
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
            }
            if (navigation) {
                val origin = selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN)
                val destination = selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION)
                val originPhrase = if (event.status == OperationStatus.COMPLETED) {
                    "Before a position change"
                } else {
                    "Before an attempted position change"
                }
                if (origin != null) {
                    PositionPreviewLink(
                        label = "From",
                        location = formatPosition(origin),
                        onClick = { onOpenPosition(selection(event, origin, originPhrase)) },
                    )
                }
                if (destination != null) {
                    if (origin == null || !sameDisplayedPosition(origin, destination)) {
                        PositionPreviewLink(
                            label = "To",
                            location = formatPosition(destination),
                            onClick = { onOpenPosition(selection(event, destination, historyEventPhrase(event))) },
                        )
                    }
                } else {
                    HistoryCaption("Destination not recorded")
                }
            } else {
                historyCandidate(event)?.let { candidate ->
                    PositionPreviewLink(
                        label = "At",
                        location = formatPosition(candidate.position),
                        onClick = {
                            onOpenPosition(selection(event, candidate.position, historyEventPhrase(event)))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PositionPreviewLink(
    label: String,
    location: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clickable(onClickLabel = "Preview $label", onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "$label · $location",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
