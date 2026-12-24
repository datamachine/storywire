package app.storywire.player.ui.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.SavedPosition

internal data class HistoryQuickPosition(
    val event: HistoryEvent,
    val origin: SavedPosition,
    val destination: SavedPosition,
)

internal data class HistorySavedPosition(
    val position: SavedPosition,
    val atMs: Long,
    val event: HistoryEvent,
    val session: HistorySession,
    val phrase: String,
    val isSessionStart: Boolean = false,
    val isNavigationOrigin: Boolean = false,
    val isLatestForSession: Boolean = false,
)

internal data class HistoryPositionSelection(
    val position: SavedPosition,
    val event: HistoryEvent,
    val session: HistorySession,
    val phrase: String,
    val showViewSession: Boolean,
)

internal fun HistoryEvent.isUndoableJump(): Boolean {
    val before = positionBeforeNavigation(this) ?: return false
    val after = selectHistoryPosition(this, HistoryPositionEndpoint.DESTINATION) ?: return false
    return reason != "context_rewind" &&
        (before.partId != after.partId || before.offsetMs / 1000 != after.offsetMs / 1000)
}

/** The newest recorded position change that can be reversed with one explicit action. */
internal fun historyQuickPosition(state: HistoryUiState): HistoryQuickPosition? {
    val event = state.recentJumps.firstOrNull { it.isUndoableJump() } ?: return null
    val origin = positionBeforeNavigation(event) ?: return null
    val destination = selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION) ?: return null
    return HistoryQuickPosition(event, origin, destination)
}

/**
 * Flattens loaded session summaries into inspectable saved positions in canonical
 * order (session ordinal, then event sequence), never timestamp order.
 */
internal fun historySavedPositions(state: HistoryUiState): List<HistorySavedPosition> {
    val quick = historyQuickPosition(state)
    val quickKey = quick?.origin?.let(::positionKey)
    val jumpsBySession = state.recentJumps.groupBy { it.sessionId }
    val emitted = mutableSetOf<PositionKey>()
    val result = mutableListOf<HistorySavedPosition>()

    for (row in state.sessions) {
        val session = row.session
        val eventsById = LinkedHashMap<String, HistoryEvent>()
        for (event in state.summaryEvents[session.id].orEmpty()) eventsById[event.id] = event
        for (event in row.events) eventsById[event.id] = event
        for (event in jumpsBySession[session.id].orEmpty()) eventsById[event.id] = event
        val events = eventsById.values.sortedWith(
            compareByDescending<HistoryEvent> { it.sequence }.thenBy { it.id },
        )
        val latest = events.firstNotNullOfOrNull { event ->
            historyCandidate(event)?.let { candidate -> event to candidate }
        }
        val earliestStart = events.asReversed().firstOrNull { event ->
            (event.kind == EventKind.START || event.kind == EventKind.RESUME) &&
                event.status == OperationStatus.COMPLETED &&
                historyCandidate(event) != null
        }

        for (event in events) {
            if (latest?.first?.id == event.id) {
                val candidate = latest.second
                emit(
                    result,
                    emitted,
                    HistorySavedPosition(
                        position = candidate.position,
                        atMs = event.atMs,
                        event = event,
                        session = session,
                        phrase = historyLatestPhrase(event, candidate.endpoint),
                        isLatestForSession = true,
                    ),
                )
            }
            if (event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY) {
                val origin = positionBeforeNavigation(event)
                if (origin != null) {
                    emit(
                        result,
                        emitted,
                        HistorySavedPosition(
                            position = origin,
                            atMs = event.atMs,
                            event = event,
                            session = session,
                            phrase = if (event.status == OperationStatus.COMPLETED) {
                                "Before a position change"
                            } else {
                                "Before an attempted position change"
                            },
                            isNavigationOrigin = true,
                        ),
                    )
                }
            }
            if (earliestStart?.id == event.id) {
                val candidate = historyCandidate(event)
                if (candidate != null) {
                    emit(
                        result,
                        emitted,
                        HistorySavedPosition(
                            position = candidate.position,
                            atMs = event.atMs,
                            event = event,
                            session = session,
                            phrase = "Start of session",
                            isSessionStart = true,
                        ),
                    )
                }
            }
        }
    }

    return if (quickKey == null) result else result.filterNot { positionKey(it.position) == quickKey }
}

private fun historyLatestPhrase(event: HistoryEvent, endpoint: HistoryPositionEndpoint): String =
    if (event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY) {
        if (endpoint == HistoryPositionEndpoint.DESTINATION) "Moved here" else "Before an attempted position change"
    } else {
        historyEventPhrase(event)
    }

private fun emit(
    result: MutableList<HistorySavedPosition>,
    emitted: MutableSet<PositionKey>,
    item: HistorySavedPosition,
) {
    if (emitted.add(positionKey(item.position))) result += item
}

private data class PositionKey(
    val recordBookId: String,
    val layoutRevision: String,
    val partId: String,
    val displayedSecond: Long,
)

private fun positionKey(position: SavedPosition) = PositionKey(
    recordBookId = position.recordBookId,
    layoutRevision = position.layoutRevision,
    partId = position.partId,
    displayedSecond = position.offsetMs / 1000L,
)
