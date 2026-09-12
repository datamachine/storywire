package com.omnitome.app.ui.records

import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.EventKind
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.HistorySession
import com.omnitome.model.records.PositionResolution
import com.omnitome.model.records.PositionResolver
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.RecordsRepository
import com.omnitome.model.records.SavedPosition
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel

/** Narrow playback seam so history tests do not need to construct a Media3 controller. */
interface HistoryPlaybackController {
    suspend fun restore(position: SavedPosition): Result<Unit>

    /** Clears through the service/coordinator when this record is currently loaded. */
    suspend fun clearHistory(recordBookId: String): Result<Unit> =
        Result.failure(IllegalStateException("Playback history service is unavailable"))

    fun isLoaded(recordBookId: String): Boolean = false

    /** Uses the catalog identity when one exists; personal record IDs are not player IDs. */
    fun isLoaded(recordBookId: String, catalogBookId: String?): Boolean =
        isLoaded(catalogBookId ?: recordBookId)
}

/** Writes a bookmark for an already selected history coordinate. It must not move playback. */
fun interface HistoryBookmarkWriter {
    suspend fun write(position: SavedPosition): Result<Bookmark>
}

data class HistorySessionRow(
    val session: HistorySession,
    val events: List<HistoryEvent> = emptyList(),
    val eventsLoaded: Boolean = false,
    val hasMoreEvents: Boolean = true,
    val expanded: Boolean = false,
    val summary: HistorySessionSummary = HistorySessionSummary(session, null, null, emptyList()),
) {
    val stableId: String get() = historySessionStableId(session)
    val label: String get() = summary.label
    val startPosition: SavedPosition? get() = summary.startPosition
    val lastPosition: SavedPosition? get() = summary.lastPosition
    val eventKinds: List<EventKind> get() = summary.eventKinds
    val isNavigationOnly: Boolean get() = summary.isNavigationOnly
    val impliesListening: Boolean get() = summary.impliesListening
}

data class HistoryUiState(
    val sessions: List<HistorySessionRow> = emptyList(),
    val events: Map<String, List<HistoryEvent>> = emptyMap(),
    val latestNavigation: HistoryEvent? = null,
    val summaryEvents: Map<String, List<HistoryEvent>> = emptyMap(),
    val expandedSessionIds: Set<String> = emptySet(),
    val expandedCheckpointIds: Set<String> = emptySet(),
    val isLoadingSessions: Boolean = false,
    val isLoadingNavigation: Boolean = false,
    val navigationError: String? = null,
    val hasMoreSessions: Boolean = true,
    val isClearing: Boolean = false,
    val timeLookup: HistoryTimeLookup? = null,
    val isUnavailable: Boolean = false,
    val isRetained: Boolean = false,
    val isRestoring: Boolean = false,
    val isBookmarking: Boolean = false,
    val error: String? = null,
    val actionError: String? = null,
    val lastBookmark: Bookmark? = null,
    val restoreSucceeded: Boolean = false,
)

data class HistoryTimeLookup(
    val sessionId: String,
    val requestedAtMs: Long,
    val event: HistoryEvent? = null,
    val isLoading: Boolean = true,
    val error: String? = null,
)

/**
 * Paginated history workflow. The repository owns ordering and generation; this class keeps only
 * bounded pages in memory and rejects responses from a refresh/clear that began earlier.
 */
class HistoryViewModel(
    private val recordsRepository: RecordsRepository,
    private val playbackController: HistoryPlaybackController,
    private val recordBookId: String,
    private val recordBook: RecordBook? = null,
    private val isMediaAvailable: Boolean = true,
    bookmarkWriter: HistoryBookmarkWriter? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val backgroundDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val _uiState = MutableStateFlow(
        HistoryUiState(
            isUnavailable = !isMediaAvailable,
            isRetained = recordBook?.catalogBookId == null,
        ),
    )
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()
    val ui: StateFlow<HistoryUiState> = uiState

    private val writer = bookmarkWriter ?: HistoryBookmarkWriter { position ->
        val now = System.currentTimeMillis()
        recordsRepository.putBookmark(
            Bookmark(
                id = UUID.randomUUID().toString(),
                position = position,
                title = null,
                note = null,
                createdAtMs = now,
                updatedAtMs = now,
            ),
        ).let { Result.success(it) }
    }

    private var sessionCursor: Long? = null
    private val eventCursors = mutableMapOf<String, Long>()
    private val descendingEventCursors = mutableMapOf<String, Long?>()
    private val eventHasMore = mutableMapOf<String, Boolean>()
    private val eventLoading = mutableMapOf<String, Long>()
    private var eventRequestCounter = 0L
    private var generation = 0L
    private var timeLookupRequest = 0L

    init {
        loadLatestNavigation()
        loadMoreSessions()
    }

    fun loadLatestNavigation() {
        if (_uiState.value.isClearing) return
        val requestGeneration = generation
        _uiState.update { it.copy(isLoadingNavigation = true, navigationError = null) }
        scope.launch(backgroundDispatcher) {
            try {
                val navigation = recordsRepository.latestNavigation(recordBookId)
                if (requestGeneration != generation) return@launch
                _uiState.update { it.copy(latestNavigation = navigation, isLoadingNavigation = false, navigationError = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (requestGeneration == generation) {
                    _uiState.update { it.copy(isLoadingNavigation = false, navigationError = error.message ?: "Could not load recent navigation") }
                }
            }
        }
    }

    /** Loads the next 50 sessions using the repository's local ordinal cursor. */
    fun loadMoreSessions() {
        val state = _uiState.value
        if (state.isClearing || state.isLoadingSessions || !state.hasMoreSessions) return
        val requestGeneration = generation
        val before = sessionCursor
        _uiState.update { it.copy(isLoadingSessions = true, error = null) }
        scope.launch(backgroundDispatcher) {
            try {
                val page = recordsRepository.sessions(recordBookId, before, PAGE_SIZE)
                if (requestGeneration != generation) return@launch
                val ordered = page.sortedByDescending { it.sessionOrdinal }
                val loadedSummaries = recordsRepository.sessionSummaryEvents(ordered.map { it.id })
                if (requestGeneration != generation) return@launch
                val summaries = _uiState.value.summaryEvents + loadedSummaries
                val currentIds = _uiState.value.sessions.mapTo(HashSet()) { it.session.id }
                val newSessions = ordered.filter { currentIds.add(it.id) }
                val nextCursor = ordered.minOfOrNull { it.sessionOrdinal }
                val cursorStalled = before != null && nextCursor == before
                sessionCursor = nextCursor
                _uiState.update { current ->
                    val rows = current.sessions + newSessions.map { session ->
                        HistorySessionRow(
                            session = session,
                            events = current.events[session.id].orEmpty(),
                            eventsLoaded = session.id in eventCursors || session.id in descendingEventCursors,
                            hasMoreEvents = current.sessions.firstOrNull { it.session.id == session.id }?.hasMoreEvents
                                ?: true,
                            expanded = session.id in current.expandedSessionIds,
                            summary = summarize(session, summaries[session.id].orEmpty()),
                        )
                    }
                    current.copy(
                        sessions = rows,
                        summaryEvents = summaries,
                        isLoadingSessions = false,
                        hasMoreSessions = page.size == PAGE_SIZE && !cursorStalled && newSessions.isNotEmpty(),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (requestGeneration == generation) {
                    _uiState.update { it.copy(isLoadingSessions = false, error = error.message ?: "Could not load history") }
                }
            }
        }
    }

    /** Starts or continues a 50-event page for a session and marks that session expanded. */
    fun loadEvents(sessionId: String) {
        if (_uiState.value.isClearing) return
        val row = _uiState.value.sessions.firstOrNull { it.session.id == sessionId } ?: return
        if (row.eventsLoaded && !row.hasMoreEvents) return
        val requestGeneration = generation
        val eventRequestId = synchronized(eventLoading) {
            if (eventLoading.containsKey(sessionId)) return
            eventRequestCounter += 1L
            eventLoading[sessionId] = eventRequestCounter
            eventRequestCounter
        }
        val after = eventCursors[sessionId] ?: 0L
        val hasDescendingCursor = descendingEventCursors.containsKey(sessionId)
        val before = if (hasDescendingCursor) descendingEventCursors[sessionId] else null
        _uiState.update { state ->
            state.copy(
                expandedSessionIds = state.expandedSessionIds + sessionId,
                sessions = state.sessions.map { row ->
                    if (row.session.id == sessionId) row.copy(expanded = true)
                    else row.copy(expanded = false)
                },
                actionError = null,
            )
        }
        scope.launch(backgroundDispatcher) {
            try {
                val descendingPage = recordsRepository.eventsBefore(sessionId, before, PAGE_SIZE)
                val usingLegacy = descendingPage.isEmpty() && !hasDescendingCursor
                val page = if (usingLegacy) recordsRepository.events(sessionId, after, PAGE_SIZE) else descendingPage
                if (requestGeneration != generation) return@launch
                val existing = _uiState.value.events[sessionId].orEmpty()
                val existingIds = existing.mapTo(HashSet()) { it.id }
                val newEvents = (if (usingLegacy) page.sortedBy { it.sequence } else page.sortedByDescending { it.sequence })
                    .filter { existingIds.add(it.id) }
                val next = if (usingLegacy) newEvents.maxOfOrNull { it.sequence } ?: after else newEvents.minOfOrNull { it.sequence }
                if (usingLegacy) eventCursors[sessionId] = next ?: after else descendingEventCursors[sessionId] = next
                eventHasMore[sessionId] = page.size == PAGE_SIZE && next != null && next != if (usingLegacy) after else before
                _uiState.update { state ->
                    val merged = existing + newEvents
                    state.copy(
                        events = state.events + (sessionId to merged),
                        sessions = state.sessions.map { row ->
                            if (row.session.id != sessionId) row else row.copy(
                                events = merged,
                                eventsLoaded = true,
                                hasMoreEvents = eventHasMore[sessionId] == true,
                                summary = if (state.summaryEvents.containsKey(sessionId)) row.summary else summarize(row.session, merged),
                            )
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (requestGeneration == generation) {
                    _uiState.update { it.copy(actionError = error.message ?: "Could not load session events") }
                }
            } finally {
                synchronized(eventLoading) {
                    if (eventLoading[sessionId] == eventRequestId) eventLoading.remove(sessionId)
                }
            }
        }
    }

    /** Alias used by the newest-first UI for the next older event page. */
    fun loadOlderEvents(sessionId: String) = loadEvents(sessionId)

    /** Finds the newest saved coordinate at or before a recorded timestamp. */
    fun findRecordedTime(sessionId: String, atMs: Long) {
        if (atMs < 0L) {
            _uiState.update {
                it.copy(timeLookup = HistoryTimeLookup(sessionId, atMs, isLoading = false, error = "Choose a valid recorded time"))
            }
            return
        }
        val requestGeneration = generation
        val requestId = ++timeLookupRequest
        _uiState.update { it.copy(timeLookup = HistoryTimeLookup(sessionId, atMs)) }
        scope.launch(backgroundDispatcher) {
            try {
                val event = recordsRepository.eventAtOrBefore(sessionId, atMs)
                if (requestGeneration != generation || requestId != timeLookupRequest) return@launch
                val anchored = event?.let {
                    val inclusiveBefore = if (it.sequence == Long.MAX_VALUE) null else it.sequence + 1L
                    recordsRepository.eventsBefore(sessionId, inclusiveBefore, PAGE_SIZE)
                        .ifEmpty { listOf(it) }
                        .sortedByDescending(HistoryEvent::sequence)
                }.orEmpty()
                if (requestGeneration != generation || requestId != timeLookupRequest) return@launch
                if (event != null) {
                    val next = anchored.minOfOrNull(HistoryEvent::sequence)
                    descendingEventCursors[sessionId] = next
                    eventHasMore[sessionId] = anchored.size >= PAGE_SIZE
                    _uiState.update { state ->
                        val mergedState = state.copy(
                            timeLookup = HistoryTimeLookup(sessionId, atMs, event, isLoading = false),
                            events = state.events + (sessionId to anchored),
                            expandedSessionIds = setOf(sessionId),
                            sessions = state.sessions.map { row ->
                                if (row.session.id == sessionId) row.copy(events = anchored, eventsLoaded = true, hasMoreEvents = eventHasMore[sessionId] == true, expanded = true) else row.copy(expanded = false)
                            },
                        )
                        mergedState
                    }
                } else {
                    _uiState.update { it.copy(timeLookup = HistoryTimeLookup(sessionId, atMs, null, isLoading = false)) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (requestGeneration == generation && requestId == timeLookupRequest) {
                    _uiState.update {
                        it.copy(timeLookup = HistoryTimeLookup(sessionId, atMs, isLoading = false, error = error.message ?: "Could not find a recorded position"))
                    }
                }
            }
        }
    }

    fun clearTimeLookup() {
        timeLookupRequest += 1L
        _uiState.update { it.copy(timeLookup = null) }
    }

    /** Refreshes from the newest ordinal while retaining expanded IDs for rows that return. */
    fun refresh() {
        generation += 1L
        timeLookupRequest += 1L
        sessionCursor = null
        eventCursors.clear()
        descendingEventCursors.clear()
        eventHasMore.clear()
        synchronized(eventLoading) { eventLoading.clear() }
        _uiState.update {
            it.copy(
                sessions = emptyList(),
                events = emptyMap(),
                summaryEvents = emptyMap(),
                latestNavigation = null,
                timeLookup = null,
                isLoadingSessions = false,
                isLoadingNavigation = false,
                hasMoreSessions = true,
                error = null,
                navigationError = null,
            )
        }
        loadLatestNavigation()
        loadMoreSessions()
    }

    fun setSessionExpanded(sessionId: String, expanded: Boolean) {
        _uiState.update { state ->
            val ids = if (expanded) setOf(sessionId) else state.expandedSessionIds - sessionId
            state.copy(
                expandedSessionIds = ids,
                sessions = state.sessions.map { row ->
                    if (row.session.id == sessionId) row.copy(expanded = expanded)
                    else if (expanded) row.copy(expanded = false) else row
                },
            )
        }
    }

    fun setCheckpointExpanded(eventId: String, expanded: Boolean) {
        _uiState.update { state ->
            val ids = if (expanded) state.expandedCheckpointIds + eventId else state.expandedCheckpointIds - eventId
            state.copy(expandedCheckpointIds = ids)
        }
    }

    /** Restores only a proven coordinate. Playback/service owns pausing and recording semantics. */
    suspend fun restore(position: SavedPosition): Result<Unit> {
        if (_uiState.value.isRestoring || _uiState.value.isClearing) {
            return Result.failure(IllegalStateException("Another history action is already in progress"))
        }
        val validation = validate(position, requireMedia = true)
        if (validation.isFailure) return validation
        _uiState.update { it.copy(isRestoring = true, restoreSucceeded = false, actionError = null) }
        return try {
            playbackController.restore(position).fold(
                onSuccess = {
                    _uiState.update { it.copy(isRestoring = false, restoreSucceeded = true, actionError = null) }
                    Result.success(Unit)
                },
                onFailure = { error ->
                    val actionable = error.message?.takeIf { it.isNotBlank() } ?: "Could not restore this position"
                    _uiState.update { it.copy(isRestoring = false, restoreSucceeded = false, actionError = actionable) }
                    Result.failure(error)
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _uiState.update { it.copy(isRestoring = false, restoreSucceeded = false, actionError = error.message ?: "Could not restore this position") }
            Result.failure(error)
        }
    }

    /** Writes a selected history coordinate and deliberately never calls playback restore. */
    suspend fun bookmark(position: SavedPosition): Result<Bookmark> {
        val validation = validate(position, requireMedia = false)
        if (validation.isFailure) return Result.failure(validation.exceptionOrNull()!!)
        _uiState.update { it.copy(isBookmarking = true, actionError = null) }
        return try {
            writer.write(position).fold(
                onSuccess = { bookmark ->
                    _uiState.update { it.copy(isBookmarking = false, lastBookmark = bookmark, actionError = null) }
                    Result.success(bookmark)
                },
                onFailure = { error ->
                    _uiState.update { it.copy(isBookmarking = false, actionError = error.message ?: "Could not save bookmark") }
                    Result.failure(error)
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _uiState.update { it.copy(isBookmarking = false, actionError = error.message ?: "Could not save bookmark") }
            Result.failure(error)
        }
    }

    /** Clears through the service when this record is loaded, otherwise through the repository. */
    suspend fun clear() {
        clearHistory()
    }

    /** Releases the workflow scope when this non-Android workflow holder is no longer needed. */
    fun close() {
        scope.cancel()
    }

    private suspend fun clearHistory() {
        if (_uiState.value.isClearing || _uiState.value.isRestoring) return
        val clearGeneration = ++generation
        timeLookupRequest += 1L
        sessionCursor = null
        eventCursors.clear()
        descendingEventCursors.clear()
        eventHasMore.clear()
        synchronized(eventLoading) { eventLoading.clear() }
        _uiState.update { it.copy(isClearing = true, latestNavigation = null, timeLookup = null) }
        val result = try {
            if (playbackController.isLoaded(recordBookId, recordBook?.catalogBookId)) {
                playbackController.clearHistory(recordBookId)
            } else {
                recordsRepository.clearHistory(recordBookId)
                Result.success(Unit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
        if (clearGeneration != generation) return
        result.fold(
            onSuccess = {
                _uiState.value = _uiState.value.copy(
                    sessions = emptyList(),
                    events = emptyMap(),
                    summaryEvents = emptyMap(),
                    latestNavigation = null,
                    expandedSessionIds = emptySet(),
                    expandedCheckpointIds = emptySet(),
                    isLoadingSessions = false,
                    isLoadingNavigation = false,
                    hasMoreSessions = false,
                    isClearing = false,
                    actionError = null,
                )
            },
            onFailure = { error -> _uiState.update { it.copy(isClearing = false, actionError = error.message ?: "Could not clear history") } },
        )
    }

    private fun validate(position: SavedPosition, requireMedia: Boolean): Result<Unit> {
        val wholeBookMs = position.wholeBookMs
        val error = when {
            position.recordBookId != recordBookId -> "Position belongs to a different record"
            position.partId.isBlank() -> "Position has no part"
            position.layoutRevision.isBlank() -> "Position has no audio layout"
            position.offsetMs < 0L -> "Position offset cannot be negative"
            wholeBookMs != null && wholeBookMs < 0L -> "Whole-book position cannot be negative"
            requireMedia && !isMediaAvailable -> "Audio media is unavailable; relink the book before restoring"
            requireMedia && recordBook != null && recordBook.catalogBookId == null ->
                "Audio media is unavailable for this retained record; relink the book before restoring"
            recordBook != null && PositionResolver.resolve(position, recordBook.layout) is PositionResolution.Unresolved ->
                (PositionResolver.resolve(position, recordBook.layout) as PositionResolution.Unresolved).reason
            else -> null
        }
        return if (error == null) Result.success(Unit) else Result.failure(IllegalArgumentException(error))
    }

    private fun summarize(session: HistorySession, events: List<HistoryEvent>): HistorySessionSummary {
        val sorted = events.sortedBy { it.sequence }
        val first = sorted.firstOrNull()
        val last = sorted.lastOrNull()
        return HistorySessionSummary(
            session = session,
            startPosition = first?.origin,
            lastPosition = last?.actual ?: last?.origin,
            eventKinds = sorted.map { it.kind },
        )
    }

    private companion object {
        const val PAGE_SIZE = 50
    }
}
