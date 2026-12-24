package app.storywire.player.ui.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.SavedPosition

internal data class HistoryPlace(
    val position: SavedPosition,
    val atMs: Long,
    val label: String,
)

internal fun HistoryEvent.isUndoableJump(): Boolean {
    val before = positionBeforeNavigation(this) ?: return false
    val after = selectHistoryPosition(this, HistoryPositionEndpoint.DESTINATION) ?: return false
    return reason != "context_rewind" &&
        (before.partId != after.partId || before.offsetMs / 1000 != after.offsetMs / 1000)
}

/** Session ordinals determine recency. A rewind can make the newest position the smallest. */
internal fun historyPlaces(state: HistoryUiState): List<HistoryPlace> {
    val places = mutableListOf<HistoryPlace>()
    for ((index, row) in state.sessions.withIndex()) {
        val events = state.summaryEvents[row.session.id].orEmpty().ifEmpty { row.events }
        val last = events.maxByOrNull { it.sequence } ?: continue
        historyCandidate(last)?.let { candidate ->
            val label = when (last.kind) {
                EventKind.PAUSE -> "Paused"
                EventKind.STOP -> "Stopped"
                EventKind.COMPLETE -> "Finished"
                EventKind.START -> "Started listening"
                EventKind.RESUME -> "Resumed"
                EventKind.CHECKPOINT -> "Last saved"
                EventKind.RECOVERY, EventKind.SEEK ->
                    if (candidate.endpoint == HistoryPositionEndpoint.DESTINATION) "Jumped here" else "Before jump"
            }
            places += HistoryPlace(candidate.position, last.atMs, label)
        }
        val first = events.minByOrNull { it.sequence } ?: continue
        if (first.kind == EventKind.START || first.kind == EventKind.RESUME) {
            historyCandidate(first)?.let {
                val label = if (index == 0) "Start of last session" else "Earlier session"
                places += HistoryPlace(it.position, first.atMs, label)
            }
        }
    }
    // Keep the newest explanation for each displayed second, including at session boundaries.
    return places.distinctBy { with(it.position) { Triple(layoutRevision, partId, offsetMs / 1000) } }
}
