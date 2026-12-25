package app.storywire.player.ui.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import app.storywire.model.records.SavedPosition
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

data class HistorySessionRow(
    val session: HistorySession,
    val events: List<HistoryEvent> = emptyList(),
    val eventsLoaded: Boolean = false,
    val hasMoreEvents: Boolean = true,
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
    val recentJumps: List<HistoryEvent> = emptyList(),
    val summaryEvents: Map<String, List<HistoryEvent>> = emptyMap(),
    val isLoadingSessions: Boolean = false,
    val isLoadingNavigation: Boolean = false,
    val loadingSessionIds: Set<String> = emptySet(),
    val isRefreshing: Boolean = false,
    val navigationError: String? = null,
    val hasMoreSessions: Boolean = true,
    val isClearing: Boolean = false,
    val isUnavailable: Boolean = false,
    val isRetained: Boolean = false,
    val isRestoring: Boolean = false,
    val error: String? = null,
    val sessionsErrorFromRefresh: Boolean = false,
    val actionError: String? = null,
    val eventError: String? = null,
    val restoreSucceeded: Boolean = false,
) {
    val latestNavigation: HistoryEvent? get() = recentJumps.firstOrNull()
}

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

    private var sessionCursor: Long? = null
    private val eventCursors = mutableMapOf<String, Long>()
    private val descendingEventCursors = mutableMapOf<String, Long?>()
    private val eventHasMore = mutableMapOf<String, Boolean>()
    private val eventLoading = mutableMapOf<String, Long>()
    private var eventRequestCounter = 0L
    private var generation = 0L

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
                val navigation = recordsRepository.recentJumps(recordBookId)
                if (requestGeneration != generation) return@launch
                _uiState.update { it.copy(recentJumps = navigation, isLoadingNavigation = false, navigationError = null) }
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
        requestSessionsPage(replace = false, before = sessionCursor)
    }

    private fun requestSessionsPage(replace: Boolean, before: Long?) {
        val requestGeneration = generation
        _uiState.update { it.copy(isLoadingSessions = true, error = null) }
        scope.launch(backgroundDispatcher) {
            try {
                val page = recordsRepository.sessions(recordBookId, before, PAGE_SIZE)
                if (requestGeneration != generation) return@launch
                val ordered = page.sortedByDescending { it.sessionOrdinal }
                val loadedSummaries = recordsRepository.sessionSummaryEvents(ordered.map { it.id })
                if (requestGeneration != generation) return@launch
                val nextCursor = ordered.minOfOrNull { it.sessionOrdinal }
                val cursorStalled = before != null && nextCursor == before
                sessionCursor = nextCursor
                _uiState.update { current ->
                    if (replace) {
                        val summaries = loadedSummaries
                        val rows = ordered.map { session ->
                            HistorySessionRow(
                                session = session,
                                summary = summarize(session, summaries[session.id].orEmpty()),
                            )
                        }
                        current.copy(
                            sessions = rows,
                            summaryEvents = summaries,
                            events = emptyMap(),
                            eventError = null,
                            isLoadingSessions = false,
                            isRefreshing = false,
                            hasMoreSessions = page.size == PAGE_SIZE && !cursorStalled && rows.isNotEmpty(),
                            error = null,
                            sessionsErrorFromRefresh = false,
                        )
                    } else {
                        val summaries = current.summaryEvents + loadedSummaries
                        val currentIds = current.sessions.mapTo(HashSet()) { it.session.id }
                        val newSessions = ordered.filter { currentIds.add(it.id) }
                        val rows = current.sessions + newSessions.map { session ->
                            HistorySessionRow(
                                session = session,
                                events = current.events[session.id].orEmpty(),
                                eventsLoaded = session.id in eventCursors || session.id in descendingEventCursors,
                                hasMoreEvents = current.sessions.firstOrNull { it.session.id == session.id }?.hasMoreEvents
                                    ?: true,
                                summary = summarize(session, summaries[session.id].orEmpty()),
                            )
                        }
                        current.copy(
                            sessions = rows,
                            summaryEvents = summaries,
                            isLoadingSessions = false,
                            hasMoreSessions = page.size == PAGE_SIZE && !cursorStalled && newSessions.isNotEmpty(),
                            error = null,
                            sessionsErrorFromRefresh = false,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (requestGeneration == generation) {
                    _uiState.update {
                        it.copy(
                            isLoadingSessions = false,
                            isRefreshing = false,
                            error = error.message ?: "Could not load history",
                            sessionsErrorFromRefresh = replace,
                        )
                    }
                }
            }
        }
    }

    /** Starts or continues a 50-event page for a session. */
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
        val loadingIds = synchronized(eventLoading) { eventLoading.keys.toSet() }
        _uiState.update { state ->
            state.copy(
                loadingSessionIds = loadingIds,
                eventError = null,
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
                        eventError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (requestGeneration == generation) {
                    _uiState.update { it.copy(eventError = error.message ?: "Could not load session events") }
                }
            } finally {
                val remaining = synchronized(eventLoading) {
                    if (eventLoading[sessionId] == eventRequestId) eventLoading.remove(sessionId)
                    eventLoading.keys.toSet()
                }
                _uiState.update { it.copy(loadingSessionIds = remaining) }
            }
        }
    }

    /** Loads a session's first event page only once; reopening an already loaded session is free. */
    fun ensureSessionLoaded(sessionId: String) {
        val row = _uiState.value.sessions.firstOrNull { it.session.id == sessionId } ?: return
        if (!row.eventsLoaded) loadEvents(sessionId)
    }

    /** Alias used by the newest-first UI for the next older event page. */
    fun loadOlderEvents(sessionId: String) = loadEvents(sessionId)

    /** Refreshes from the newest ordinal while keeping current content visible until it succeeds. */
    fun refresh() {
        if (_uiState.value.isClearing) return
        generation += 1L
        sessionCursor = null
        eventCursors.clear()
        descendingEventCursors.clear()
        eventHasMore.clear()
        synchronized(eventLoading) { eventLoading.clear() }
        _uiState.update {
            it.copy(
                isRefreshing = true,
                isLoadingSessions = false,
                isLoadingNavigation = false,
                loadingSessionIds = emptySet(),
                error = null,
                sessionsErrorFromRefresh = false,
                navigationError = null,
                actionError = null,
                eventError = null,
            )
        }
        loadLatestNavigation()
        requestSessionsPage(replace = true, before = null)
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

    /** Clears through the service when this record is loaded, otherwise through the repository. */
    suspend fun clear(): Boolean = clearHistory()

    fun isCurrentBookLoaded(): Boolean = playbackController.isLoaded(recordBookId, recordBook?.catalogBookId)

    fun clearActionError() {
        _uiState.update { it.copy(actionError = null) }
    }

    fun clearSessionError() {
        _uiState.update { it.copy(eventError = null) }
    }

    /** Releases the workflow scope when this non-Android workflow holder is no longer needed. */
    fun close() {
        scope.cancel()
    }

    private suspend fun clearHistory(): Boolean {
        if (_uiState.value.isClearing || _uiState.value.isRestoring) return false
        val clearGeneration = ++generation
        synchronized(eventLoading) { eventLoading.clear() }
        _uiState.update {
            it.copy(
                isClearing = true,
                actionError = null,
                eventError = null,
                loadingSessionIds = emptySet(),
                isLoadingSessions = false,
                isLoadingNavigation = false,
                isRefreshing = false,
            )
        }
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
        if (clearGeneration != generation) return false
        return result.fold(
            onSuccess = {
                sessionCursor = null
                eventCursors.clear()
                descendingEventCursors.clear()
                eventHasMore.clear()
                synchronized(eventLoading) { eventLoading.clear() }
                _uiState.value = _uiState.value.copy(
                    sessions = emptyList(),
                    events = emptyMap(),
                    summaryEvents = emptyMap(),
                    recentJumps = emptyList(),
                    loadingSessionIds = emptySet(),
                    isLoadingSessions = false,
                    isLoadingNavigation = false,
                    isRefreshing = false,
                    hasMoreSessions = true,
                    isClearing = false,
                    error = null,
                    sessionsErrorFromRefresh = false,
                    actionError = null,
                    eventError = null,
                    restoreSucceeded = false,
                )
                loadLatestNavigation()
                requestSessionsPage(replace = true, before = null)
                true
            },
            onFailure = { error ->
                _uiState.update { it.copy(isClearing = false, actionError = error.message ?: "Could not clear history") }
                false
            },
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
            listeningMs = if (session.navigationOnly) 0L else historyListeningMs(sorted),
        )
    }

    private companion object {
        const val PAGE_SIZE = 50
    }
}
