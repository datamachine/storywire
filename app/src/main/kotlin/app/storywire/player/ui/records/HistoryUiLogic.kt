package app.storywire.player.ui.records

import app.storywire.player.ui.formatTime
import app.storywire.model.Book
import app.storywire.player.ui.hasFileChapters
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.SavedPosition

/** The two safe coordinates a seek record can expose to an explicit restore action. */
enum class HistoryPositionEndpoint { ORIGIN, DESTINATION }

/** A safe, explicit coordinate that can be offered by the history UI. */
data class HistoryCandidate(
    val event: HistoryEvent,
    val endpoint: HistoryPositionEndpoint,
    val position: SavedPosition,
    val label: String,
)

/** Presentation-only timeline items. Every item retains the underlying event IDs. */
sealed interface HistoryTimelineItem {
    val stableId: String
    val events: List<HistoryEvent>
}

data class HistoryEventItem(
    override val events: List<HistoryEvent>,
) : HistoryTimelineItem {
    init { require(events.size == 1) }
    val event: HistoryEvent get() = events.single()
    override val stableId: String get() = historyEventStableId(event)
}

data class HistoryPauseResumeGroup(
    override val events: List<HistoryEvent>,
    val mayContinue: Boolean,
) : HistoryTimelineItem {
    init { require(events.size >= 2) }
    override val stableId: String get() = "history-group:pause-resume:${events.first().id}"
}

data class HistoryCheckpointGroup(
    override val events: List<HistoryEvent>,
    val mayContinue: Boolean,
) : HistoryTimelineItem {
    init { require(events.size >= 2) }
    override val stableId: String get() = "history-group:checkpoint:${events.first().id}"
}

/** Selects the only endpoint that can safely represent this event in recovery browsing. */
fun historyCandidate(event: HistoryEvent): HistoryCandidate? {
    val actual = event.actual
    return when (event.kind) {
        EventKind.SEEK, EventKind.RECOVERY -> if (event.status == OperationStatus.COMPLETED && actual != null) {
            HistoryCandidate(event, HistoryPositionEndpoint.DESTINATION, actual, "After ${event.kind.displayLabel()}")
        } else {
            HistoryCandidate(event, HistoryPositionEndpoint.ORIGIN, event.origin, "Before ${event.kind.displayLabel().lowercase()}")
        }
        EventKind.START, EventKind.RESUME, EventKind.PAUSE, EventKind.STOP, EventKind.COMPLETE, EventKind.CHECKPOINT ->
            if (event.status == OperationStatus.COMPLETED) {
                val position = actual ?: event.origin
                HistoryCandidate(event, if (actual != null) HistoryPositionEndpoint.DESTINATION else HistoryPositionEndpoint.ORIGIN, position, "Saved position")
            } else null
    }
}

/** The shortcut reverses a jump even when the operation completed successfully. */
internal fun positionBeforeNavigation(event: HistoryEvent): SavedPosition? = when (event.kind) {
    EventKind.SEEK, EventKind.RECOVERY -> event.origin
    else -> null
}

/** Formats a saved coordinate for people; persisted IDs remain an implementation detail. */
fun historyPositionLabel(
    position: SavedPosition,
    catalogBook: Book?,
    layout: MediaLayout,
): String {
    return "${historyLocationLabel(position, catalogBook, layout)} · ${historyPositionTime(position, layout)}"
}

internal fun historyPositionTime(position: SavedPosition, layout: MediaLayout): String {
    if (layout.parts.size == 1) return formatTime(position.offsetMs)
    position.wholeBookMs?.takeIf { it >= 0L }?.let { return formatTime(it) }
    val index = layout.parts.indexOfFirst { it.id == position.partId }
    if (index < 0) return formatTime(position.offsetMs)
    var elapsed = position.offsetMs
    for (part in layout.parts.take(index)) {
        val duration = part.durationMs?.takeIf { it > 0L }
            ?: return "${formatTime(position.offsetMs)} into chapter ${index + 1}"
        elapsed += duration
    }
    return formatTime(elapsed)
}

/** Count only recorded playing intervals, ending an interrupted session at its last evidence. */
internal fun historyListeningMs(events: List<HistoryEvent>): Long {
    var started: Long? = null
    var elapsed = 0L
    for (event in events) {
        if (event.status != OperationStatus.COMPLETED) continue
        when (event.kind) {
            EventKind.START, EventKind.RESUME -> if (started == null) started = event.atMs
            EventKind.PAUSE, EventKind.STOP, EventKind.COMPLETE -> {
                started?.let { elapsed += (event.atMs - it).coerceAtLeast(0L) }
                started = null
            }
            else -> Unit
        }
    }
    started?.let { elapsed += (events.last().atMs - it).coerceAtLeast(0L) }
    return elapsed
}

internal fun historyLocationLabel(
    position: SavedPosition,
    catalogBook: Book?,
    layout: MediaLayout?,
): String {
    val partIndex = layout?.parts?.indexOfFirst { it.id == position.partId }
        ?.takeIf { it >= 0 }
        ?: catalogBook?.parts?.indexOfFirst { it.id == position.partId }?.takeIf { it >= 0 }
    val wholeBookMs = position.wholeBookMs ?: partIndex?.let { index ->
        catalogBook?.wholeBookPosition(index, position.offsetMs)
    }
    val chapter = catalogBook
        ?.takeIf { !it.hasFileChapters() }
        ?.chapters
        ?.withIndex()
        ?.firstOrNull { (index, chapter) ->
            wholeBookMs != null && wholeBookMs >= chapter.startMs &&
                (wholeBookMs < chapter.endMs || (index == catalogBook.chapters.lastIndex && wholeBookMs <= chapter.endMs))
        }
    val location = chapter?.let { (index, value) ->
        "Chapter ${index + 1}${value.title.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()}"
    } ?: partIndex?.let { index ->
        val title = catalogBook?.parts?.getOrNull(index)?.title?.let(::historyPartTitle)
            ?.takeUnless { it.equals(catalogBook.title, ignoreCase = true) || it == "Part ${index + 1}" }
        "Chapter ${index + 1}${title?.let { " · $it" }.orEmpty()}"
    } ?: "Saved position"
    return location
}

/** File names do not add useful context when the ordinal already identifies the part. */
private fun historyPartTitle(title: String): String? {
    val trimmed = title.trim()
    if (trimmed.isEmpty() || AUDIO_FILE_NAME_PATTERN.matches(trimmed)) return null
    return trimmed
}

private val AUDIO_FILE_NAME_PATTERN = Regex("(?i)^.+\\.(aac|flac|m4a|m4b|mp3|ogg|wav)$")

/** Avoid repeating an identical start/end coordinate in compact session summaries. */
fun historySessionPositionSummary(start: String?, last: String?): String = when {
    start == null && last == null -> "No saved position"
    start == null -> last.orEmpty()
    last == null -> start
    start == last -> start
    " · " in start && start.substringBeforeLast(" · ") == last.substringBeforeLast(" · ") ->
        "$start → ${last.substringAfterLast(" · ")}"
    else -> "$start → $last"
}

/** Explains why a saved coordinate cannot be previewed or opened, or null when it is usable. */
internal fun historyPositionUnavailableReason(
    position: SavedPosition,
    layout: MediaLayout,
    isRetained: Boolean,
    isUnavailable: Boolean,
): String? = when {
    isRetained -> "This book was removed from your library. Relink it from Saved records to use this position."
    isUnavailable -> "Audio for this book isn't available. Reconnect its source to use this position."
    PositionResolver.resolve(position, layout) is PositionResolution.Unresolved ->
        "This position can't be used with the current audio layout."
    else -> null
}

internal fun historyQuickUnavailableReason(
    position: SavedPosition,
    layout: MediaLayout,
    isRetained: Boolean,
    isUnavailable: Boolean,
): String? = when {
    isRetained -> "Relink this book to go back."
    isUnavailable -> "Audio is unavailable."
    PositionResolver.resolve(position, layout) is PositionResolution.Unresolved ->
        "This position can't be used with the current audio layout."
    else -> null
}

/** Runs a history restore directly from an endpoint action, then opens the player on success. */
suspend fun restoreHistoryPositionImmediately(
    position: SavedPosition,
    restoreEnabled: Boolean,
    restore: suspend (SavedPosition) -> Result<Unit>,
    onRestored: () -> Unit,
): Result<Unit> {
    if (!restoreEnabled) return Result.failure(IllegalStateException("Restore unavailable"))
    return restore(position).also { result ->
        if (result.isSuccess) onRestored()
    }
}

/** Groups only exact, conservative runs in a newest-first loaded event page. */
fun groupHistoryEvents(events: List<HistoryEvent>, hasOlderPage: Boolean): List<HistoryTimelineItem> {
    val ordered = events.sortedByDescending { it.sequence }
    val result = mutableListOf<HistoryTimelineItem>()
    var index = 0
    while (index < ordered.size) {
        val pause = takePauseResumeGroup(ordered, index)
        if (pause.size >= 2) {
            result += HistoryPauseResumeGroup(pause, mayContinue = pause.size > 1 && index + pause.size == ordered.size && hasOlderPage)
            index += pause.size
            continue
        }
        val checkpoints = takeCheckpointGroup(ordered, index)
        if (checkpoints.size >= 2) {
            result += HistoryCheckpointGroup(checkpoints, mayContinue = index + checkpoints.size == ordered.size && hasOlderPage)
            index += checkpoints.size
            continue
        }
        result += HistoryEventItem(listOf(ordered[index]))
        index++
    }
    return result
}

private fun takePauseResumeGroup(events: List<HistoryEvent>, start: Int): List<HistoryEvent> {
    val first = events.getOrNull(start) ?: return emptyList()
    if (!isPauseResume(first)) return emptyList()
    val firstCandidate = historyCandidate(first) ?: return emptyList()
    val group = mutableListOf(first)
    var index = start + 1
    while (index < events.size) {
        val next = events[index]
        val candidate = historyCandidate(next) ?: break
        if (!isPauseResume(next) || next.reason != first.reason || next.relatedEventId != null ||
            candidate.position != firstCandidate.position
        ) break
        group += next
        index++
    }
    return group
}

private fun isPauseResume(event: HistoryEvent): Boolean =
    event.kind == EventKind.PAUSE || event.kind == EventKind.RESUME

private fun takeCheckpointGroup(events: List<HistoryEvent>, start: Int): List<HistoryEvent> {
    val first = events.getOrNull(start) ?: return emptyList()
    if (first.kind != EventKind.CHECKPOINT || first.status != OperationStatus.COMPLETED || first.relatedEventId != null) return emptyList()
    val firstPosition = historyCandidate(first)?.position ?: return emptyList()
    val group = mutableListOf(first)
    var index = start + 1
    while (index < events.size && group.size < MAX_CHECKPOINT_GROUP_SIZE) {
        val next = events[index]
        val nextPosition = historyCandidate(next)?.position ?: break
        if (next.kind != EventKind.CHECKPOINT || next.status != OperationStatus.COMPLETED || next.relatedEventId != null ||
            next.reason != first.reason || nextPosition.recordBookId != firstPosition.recordBookId ||
            nextPosition.layoutRevision != firstPosition.layoutRevision || nextPosition.partId != firstPosition.partId
        ) break
        val candidateEvents = group + next
        val chronological = candidateEvents.reversed()
        val timestampsOk = chronological.zipWithNext().all { (a, b) -> b.atMs >= a.atMs }
        val offsetsOk = chronological.zipWithNext().all { (a, b) ->
            val ap = historyCandidate(a)?.position?.offsetMs ?: return@all false
            val bp = historyCandidate(b)?.position?.offsetMs ?: return@all false
            bp >= ap
        }
        val span = chronological.last().atMs - chronological.first().atMs
        if (!timestampsOk || !offsetsOk || span > CHECKPOINT_GROUP_WINDOW_MS) break
        group += next
        index++
    }
    return group
}

private const val MAX_CHECKPOINT_GROUP_SIZE = 30
private const val CHECKPOINT_GROUP_WINDOW_MS = 5 * 60 * 1_000L

private fun EventKind.displayLabel(): String = name.lowercase().replaceFirstChar { it.uppercase() }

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
    HistoryPositionEndpoint.ORIGIN -> event.origin.takeIf {
        event.kind == EventKind.SEEK || event.kind == EventKind.RECOVERY || event.status == OperationStatus.COMPLETED
    }
    HistoryPositionEndpoint.DESTINATION -> event.actual
        ?.takeIf { event.status == OperationStatus.COMPLETED }
}

/** Whether an explicit restore control may be offered for this event endpoint. */
fun historyRestoreEnabled(event: HistoryEvent, endpoint: HistoryPositionEndpoint): Boolean =
    selectHistoryPosition(event, endpoint) != null &&
        (endpoint == HistoryPositionEndpoint.ORIGIN || event.status == OperationStatus.COMPLETED)

/** A compact, UI-ready summary that remains useful before events are expanded. */
data class HistorySessionSummary(
    val session: HistorySession,
    val startPosition: SavedPosition?,
    val lastPosition: SavedPosition?,
    val eventKinds: List<EventKind>,
    val listeningMs: Long = 0L,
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
