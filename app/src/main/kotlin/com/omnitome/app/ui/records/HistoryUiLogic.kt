package com.omnitome.app.ui.records

import com.omnitome.model.records.EventKind
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.HistorySession
import com.omnitome.model.records.OperationStatus
import com.omnitome.model.records.SavedPosition

/** The two safe coordinates a seek record can expose to an explicit restore action. */
enum class HistoryPositionEndpoint { ORIGIN, DESTINATION }

/** Stable keys used by lazy lists; IDs are never derived from titles or timestamps. */
fun historySessionStableId(session: HistorySession): String = "history-session:${session.id}"

fun historyEventStableId(event: HistoryEvent): String = "history-event:${event.id}"

fun historyEndpointStableId(event: HistoryEvent, endpoint: HistoryPositionEndpoint): String =
    "${historyEventStableId(event)}:${endpoint.name.lowercase()}"

/** Returns an endpoint only when the persisted event has a usable, completed destination. */
fun selectHistoryPosition(
    event: HistoryEvent,
    endpoint: HistoryPositionEndpoint,
): SavedPosition? = when (endpoint) {
    HistoryPositionEndpoint.ORIGIN -> event.origin
    HistoryPositionEndpoint.DESTINATION -> event.actual
        ?.takeIf { event.status == OperationStatus.COMPLETED }
}

/** Whether an explicit restore control may be offered for this event endpoint. */
fun historyRestoreEnabled(event: HistoryEvent, endpoint: HistoryPositionEndpoint): Boolean =
    selectHistoryPosition(event, endpoint) != null &&
        (endpoint == HistoryPositionEndpoint.ORIGIN || event.status == OperationStatus.COMPLETED)

fun historySessionLabel(session: HistorySession): String = when {
    session.navigationOnly -> "Navigation only"
    session.interrupted -> "Interrupted"
    else -> "Listening session"
}

/** A compact, UI-ready summary that remains useful before events are expanded. */
data class HistorySessionSummary(
    val session: HistorySession,
    val startPosition: SavedPosition?,
    val lastPosition: SavedPosition?,
    val eventKinds: List<EventKind>,
    val label: String = historySessionLabel(session),
    val isNavigationOnly: Boolean = session.navigationOnly,
    val impliesListening: Boolean = !session.navigationOnly,
    val stableId: String = historySessionStableId(session),
)

/** The inline error remains actionable even when an earlier page is already on screen. */
fun historyPagingErrorMessage(state: HistoryUiState): String? = state.error

/** Preserve a service Result.failure instead of treating the nested Result as success. */
suspend fun propagateHistoryClear(operation: suspend () -> Result<Unit>): Result<Unit> = try {
    operation()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    Result.failure(error)
}
