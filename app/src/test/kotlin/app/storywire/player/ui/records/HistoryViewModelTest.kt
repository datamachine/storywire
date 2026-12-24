package app.storywire.player.ui.records

import app.storywire.model.Book
import app.storywire.model.PlaybackProgress
import app.storywire.model.records.Bookmark
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import app.storywire.model.records.SavedPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun destinationRestoreIsEnabledOnlyForCompletedActualPosition() {
        val completed = event("completed", "session", 1L).copy(
            kind = EventKind.SEEK,
            actual = position(2_000L),
            status = OperationStatus.COMPLETED,
        )
        val pending = completed.copy(id = "pending", status = OperationStatus.PENDING)
        val failed = completed.copy(id = "failed", status = OperationStatus.FAILED)

        assertTrue(historyRestoreEnabled(completed, HistoryPositionEndpoint.DESTINATION))
        assertFalse(historyRestoreEnabled(pending, HistoryPositionEndpoint.DESTINATION))
        assertFalse(historyRestoreEnabled(failed, HistoryPositionEndpoint.DESTINATION))
        assertTrue(historyRestoreEnabled(completed, HistoryPositionEndpoint.ORIGIN))
    }

    @Test
    fun sessionsUseOrdinalCursorAndFiftyItemPages() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = (100L downTo 51L).map { session("s$it", it) }
        repository.sessionPages[51L] = listOf(session("s50", 50L))
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)

        advanceUntilIdle()
        assertEquals(50, vm.uiState.value.sessions.size)
        assertEquals(50, repository.sessionCalls.single().limit)
        vm.loadMoreSessions()
        advanceUntilIdle()
        assertEquals(listOf(null, 51L), repository.sessionCalls.map { it.before })
        assertEquals("s50", vm.uiState.value.sessions.last().session.id)
    }

    @Test
    fun eventPagesUseSequenceCursorAndStableEventIds() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(session("session", 2L))
        repository.eventPages["session" to 0L] = (1L..50L).map { event("e$it", "session", it) }
        repository.eventPages["session" to 50L] = listOf(event("e51", "session", 51L))
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()

        vm.loadEvents("session")
        advanceUntilIdle()
        assertEquals(50, vm.uiState.value.events["session"]?.size)
        assertEquals("history-event:e1", historyEventStableId(vm.uiState.value.events["session"]!!.first()))
        vm.loadEvents("session")
        advanceUntilIdle()
        assertEquals(listOf(0L, 50L), repository.eventCalls.map { it.afterSequence })
        assertEquals(51, vm.uiState.value.events["session"]?.size)
    }

    @Test
    fun refreshKeepsContentVisibleUntilNewPageArrives() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(session("session", 1L))
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()
        val gate = CompletableDeferred<List<HistorySession>>()
        repository.sessionGate = gate
        val refreshed = listOf(session("session-2", 2L))

        vm.refresh()
        runCurrent()

        assertTrue(vm.uiState.value.isRefreshing)
        assertEquals("session", vm.uiState.value.sessions.single().session.id)
        gate.complete(refreshed)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals("session-2", vm.uiState.value.sessions.single().session.id)
    }

    @Test
    fun refreshFailureKeepsLoadedContentAndMarksRefreshRetry() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(session("session", 1L))
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()
        repository.sessionFailure = IllegalStateException("offline")

        vm.refresh()
        advanceUntilIdle()

        assertEquals("session", vm.uiState.value.sessions.single().session.id)
        assertEquals("offline", vm.uiState.value.error)
        assertTrue(vm.uiState.value.sessionsErrorFromRefresh)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun latestNavigationStaysIndependentFromSessionPaging() = runTest {
        val repository = FakeRecordsRepository().apply {
            sessionPages[null] = listOf(session("session", 1L))
            latestNavigationResult = event("jump", "session", 2L, EventKind.SEEK)
        }
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()

        assertEquals("jump", vm.uiState.value.latestNavigation?.id)
        assertEquals(1, vm.uiState.value.sessions.size)
    }

    @Test
    fun summariesLabelInterruptedAndPositionChangesOnlyWithoutInventingListening() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(
            session("both", 3L, interrupted = true, navigationOnly = true),
            session("navigation", 2L, navigationOnly = true),
            session("interrupted", 1L, interrupted = true),
        )
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()

        assertEquals("Interrupted · Position changes only", vm.uiState.value.sessions[0].label)
        assertEquals("Position changes only", vm.uiState.value.sessions[1].label)
        assertEquals("Interrupted", vm.uiState.value.sessions[2].label)
        assertTrue(vm.uiState.value.sessions[1].isNavigationOnly)
        assertFalse(vm.uiState.value.sessions[1].impliesListening)
    }

    @Test
    fun seekSelectionSupportsOriginAndDestinationByEventId() = runTest {
        val event = event("seek", "session", 1L, kind = EventKind.SEEK)
            .copy(requested = position(2_000L), actual = position(3_000L))
        assertEquals(event.origin, selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN))
        assertEquals(event.actual, selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION))
    }

    @Test
    fun failedAndPendingRecoveryEventsCannotSelectDestination() {
        val origin = position(1_000L)
        val destination = position(3_000L)
        listOf(OperationStatus.FAILED, OperationStatus.PENDING, OperationStatus.INTERRUPTED).forEach { status ->
            val event = event("recovery-$status", "session", 1L, EventKind.RECOVERY)
                .copy(origin = origin, actual = destination, status = status)
            assertEquals(origin, selectHistoryPosition(event, HistoryPositionEndpoint.ORIGIN))
            assertNull(selectHistoryPosition(event, HistoryPositionEndpoint.DESTINATION))
        }
    }

    @Test
    fun restoreValidatesCoordinatesAndReportsFailureWithoutClaimingSuccess() = runTest {
        val playback = FakePlayback()
        val vm = HistoryViewModel(FakeRecordsRepository(), playback, RECORD_BOOK_ID)
        val result = vm.restore(position(-1L))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("offset"))
        assertTrue(playback.restored.isEmpty())
    }

    @Test
    fun restoreDelegatesAndDoesNotImplementItsOwnPlayingState() = runTest {
        val playback = FakePlayback()
        val vm = HistoryViewModel(FakeRecordsRepository(), playback, RECORD_BOOK_ID)
        val result = vm.restore(position(9_000L))
        assertTrue(result.isSuccess)
        assertEquals(listOf(position(9_000L)), playback.restored)
        assertFalse(vm.uiState.value.isRestoring)
    }

    @Test
    fun failedRestoreReturnsControllerError() = runTest {
        val playback = FakePlayback().apply { restoreFailure = IllegalStateException("media unavailable") }
        val vm = HistoryViewModel(FakeRecordsRepository(), playback, RECORD_BOOK_ID)
        val result = vm.restore(position(2_000L))
        assertTrue(result.isFailure)
        assertEquals("media unavailable", result.exceptionOrNull()!!.message)
    }

    @Test
    fun clearUsesLoadedServiceAndDropsStalePageResults() = runTest {
        val repository = FakeRecordsRepository()
        val stalePage = listOf(session("stale", 1L))
        repository.sessionPages[null] = stalePage
        repository.sessionGate = CompletableDeferred()
        val playback = FakePlayback().apply { loadedRecordBookId = RECORD_BOOK_ID }
        val vm = HistoryViewModel(repository, playback, RECORD_BOOK_ID)
        runCurrent()
        val clear = launch { vm.clear() }
        repository.sessionPages.clear()
        advanceUntilIdle()
        repository.sessionGate!!.complete(stalePage)
        advanceUntilIdle()
        clear.join()
        assertEquals(1, playback.clearCalls)
        assertEquals(0, repository.clearCalls)
        assertTrue(vm.uiState.value.sessions.isEmpty())
        assertFalse(vm.uiState.value.hasMoreSessions)
    }

    @Test
    fun clearReloadsHistorySoANewActiveSessionAppears() = runTest {
        val repository = FakeRecordsRepository()
        val playback = FakePlayback().apply {
            loadedRecordBookId = RECORD_BOOK_ID
            afterClear = {
                repository.sessionPages[null] = listOf(session("new-session", 2L))
            }
        }
        val vm = HistoryViewModel(repository, playback, RECORD_BOOK_ID)
        advanceUntilIdle()

        val cleared = vm.clear()
        advanceUntilIdle()

        assertTrue(cleared)
        assertEquals(listOf("new-session"), vm.uiState.value.sessions.map { it.session.id })
    }

    @Test
    fun ensureSessionLoadedReusesAnAlreadyLoadedPage() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(session("session", 1L))
        repository.eventPages["session" to 0L] = (1L..50L).map { event("e$it", "session", it) }
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()

        vm.ensureSessionLoaded("session")
        advanceUntilIdle()
        vm.ensureSessionLoaded("session")
        advanceUntilIdle()
        vm.loadOlderEvents("session")
        advanceUntilIdle()

        assertEquals(listOf(0L, 50L), repository.eventCalls.map { it.afterSequence })
        assertFalse(vm.uiState.value.loadingSessionIds.contains("session"))
    }

    @Test
    fun failedClearDuringRefreshDoesNotLeaveLoadingStateStuck() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(session("session", 1L))
        val playback = FakePlayback().apply {
            loadedRecordBookId = RECORD_BOOK_ID
            clearFailure = IllegalStateException("service unavailable")
        }
        val vm = HistoryViewModel(repository, playback, RECORD_BOOK_ID)
        advanceUntilIdle()
        val gate = CompletableDeferred<List<HistorySession>>()
        repository.sessionGate = gate
        vm.refresh()
        runCurrent()

        val cleared = vm.clear()
        advanceUntilIdle()

        assertFalse(cleared)
        assertFalse(vm.uiState.value.isClearing)
        assertFalse(vm.uiState.value.isLoadingSessions)
        assertFalse(vm.uiState.value.isLoadingNavigation)
        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals("session", vm.uiState.value.sessions.single().session.id)
        assertEquals("service unavailable", vm.uiState.value.actionError)
        gate.complete(emptyList())
        advanceUntilIdle()
        assertEquals("session", vm.uiState.value.sessions.single().session.id)
    }

    @Test
    fun eventLoadFailureKeepsLoadedEventsAndExposesRetry() = runTest {
        val repository = FakeRecordsRepository()
        repository.sessionPages[null] = listOf(session("session", 1L))
        repository.eventPages["session" to 0L] = (1L..50L).map { event("e$it", "session", it) }
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()
        vm.ensureSessionLoaded("session")
        advanceUntilIdle()
        repository.eventFailure = IllegalStateException("events offline")

        vm.loadOlderEvents("session")
        advanceUntilIdle()

        assertEquals(50, vm.uiState.value.events["session"]?.size)
        assertEquals("events offline", vm.uiState.value.eventError)
        assertFalse(vm.uiState.value.loadingSessionIds.contains("session"))

        repository.eventFailure = null
        repository.eventPages["session" to 50L] = listOf(event("e51", "session", 51L))
        vm.loadOlderEvents("session")
        advanceUntilIdle()
        assertEquals(51, vm.uiState.value.events["session"]?.size)
        assertNull(vm.uiState.value.eventError)
    }

    @Test
    fun clearUsesCatalogIdentityWhenPersonalRecordIdDiffers() = runTest {
        val repository = FakeRecordsRepository()
        val playback = FakePlayback().apply { loadedCatalogBookId = "catalog-book" }
        val record = RecordBook(
            id = RECORD_BOOK_ID,
            catalogBookId = "catalog-book",
            title = "Book",
            author = null,
            layout = MediaLayout("layout", listOf(app.storywire.model.records.LayoutPart("part", 10_000L))),
        )
        val vm = HistoryViewModel(repository, playback, RECORD_BOOK_ID, recordBook = record)

        vm.clear()

        assertEquals(1, playback.clearCalls)
        assertEquals(0, repository.clearCalls)
    }

    @Test
    fun failedLoadedServiceClearDoesNotClearUiOrRepository() = runTest {
        val repository = FakeRecordsRepository().apply { sessionPages[null] = listOf(session("session", 1L)) }
        val playback = FakePlayback().apply {
            loadedRecordBookId = RECORD_BOOK_ID
            clearFailure = IllegalStateException("service unavailable")
        }
        val vm = HistoryViewModel(repository, playback, RECORD_BOOK_ID)
        advanceUntilIdle()

        vm.clear()

        assertEquals(1, vm.uiState.value.sessions.size)
        assertEquals(0, repository.clearCalls)
        assertEquals("service unavailable", vm.uiState.value.actionError)
    }

    @Test
    fun serviceClearFailureIsNotCoercedToSuccess() = runTest {
        val failure = IllegalStateException("service unavailable")

        val result = propagateHistoryClear { Result.failure(failure) }

        assertTrue(result.isFailure)
        assertEquals(failure, result.exceptionOrNull())
    }

    @Test
    fun pagingErrorRemainsAvailableWhenOlderPageFailsAfterRowsLoaded() = runTest {
        val repository = FakeRecordsRepository().apply {
            sessionPages[null] = (51L downTo 2L).map { session("session-$it", it) }
        }
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()
        repository.sessionFailure = IllegalStateException("older page unavailable")

        vm.loadMoreSessions()
        advanceUntilIdle()

        assertEquals(50, vm.uiState.value.sessions.size)
        assertEquals("older page unavailable", historyPagingErrorMessage(vm.uiState.value))
    }

    @Test
    fun clearUsesRepositoryWhenBookIsNotLoaded() = runTest {
        val repository = FakeRecordsRepository()
        val vm = HistoryViewModel(repository, FakePlayback(), RECORD_BOOK_ID)
        advanceUntilIdle()
        vm.clear()
        assertEquals(1, repository.clearCalls)
    }

    @Test
    fun retainedRecordsRemainInspectableButRestoreIsExplicitlyUnavailable() = runTest {
        val playback = FakePlayback()
        val retained = RecordBook(
            id = RECORD_BOOK_ID,
            catalogBookId = null,
            title = "Retained",
            author = null,
            layout = MediaLayout("layout", listOf(app.storywire.model.records.LayoutPart("part", 10_000L))),
        )
        val vm = HistoryViewModel(
            FakeRecordsRepository(), playback, RECORD_BOOK_ID, recordBook = retained,
        )
        val result = vm.restore(position(1_000L))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("unavailable"))
        assertTrue(playback.restored.isEmpty())
    }

    private class FakePlayback : HistoryPlaybackController {
        val restored = mutableListOf<SavedPosition>()
        var restoreFailure: Throwable? = null
        var loadedRecordBookId: String? = null
        var loadedCatalogBookId: String? = null
        var clearFailure: Throwable? = null
        var afterClear: (() -> Unit)? = null
        var clearCalls = 0

        override fun isLoaded(recordBookId: String): Boolean = loadedRecordBookId == recordBookId

        override fun isLoaded(recordBookId: String, catalogBookId: String?): Boolean =
            (catalogBookId != null && loadedCatalogBookId == catalogBookId) || loadedRecordBookId == recordBookId

        override suspend fun restore(position: SavedPosition): Result<Unit> {
            restoreFailure?.let { return Result.failure(it) }
            restored += position
            return Result.success(Unit)
        }

        override suspend fun clearHistory(recordBookId: String): Result<Unit> {
            clearCalls += 1
            clearFailure?.let { return Result.failure(it) }
            afterClear?.invoke()
            return Result.success(Unit)
        }
    }

    private class FakeRecordsRepository : RecordsRepository {
        val sessionPages = mutableMapOf<Long?, List<HistorySession>>()
        val eventPages = mutableMapOf<Pair<String, Long>, List<HistoryEvent>>()
        var sessionGate: CompletableDeferred<List<HistorySession>>? = null
        var sessionFailure: Throwable? = null
        var eventFailure: Throwable? = null
        var latestNavigationResult: HistoryEvent? = null
        var sessionsAfterClear: List<HistorySession>? = null
        private var sessionGateConsumed = false
        val sessionCalls = mutableListOf<SessionCall>()
        val eventCalls = mutableListOf<EventCall>()
        var clearCalls = 0

        override suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession> {
            sessionCalls += SessionCall(before, limit)
            sessionFailure?.let { throw it }
            val gate = sessionGate
            if (gate != null && !sessionGateConsumed) {
                sessionGateConsumed = true
                return gate.await()
            }
            return sessionPages[before].orEmpty()
        }

        override suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent> {
            eventCalls += EventCall(afterSequence, limit)
            eventFailure?.let { throw it }
            return eventPages[sessionId to afterSequence].orEmpty()
        }

        override suspend fun latestNavigation(recordBookId: String): HistoryEvent? = latestNavigationResult

        override suspend fun clearHistory(recordBookId: String): Long {
            clearCalls += 1
            sessionPages.clear()
            eventPages.clear()
            latestNavigationResult = null
            sessionsAfterClear?.let { sessionPages[null] = it }
            return 1L
        }

        override suspend fun attach(book: Book): RecordBook = error("unused")
        override suspend fun bookmark(id: String): Bookmark? = null
        override suspend fun recordBook(catalogBookId: String): RecordBook? = null
        override suspend fun putBookmark(bookmark: Bookmark): Bookmark = bookmark
        override suspend fun deleteBookmark(id: String): Bookmark? = null
        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> = MutableStateFlow(emptyList())
        override suspend fun beginSession(session: HistorySession): Long = 0L
        override suspend fun append(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean = true
        override suspend fun finish(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean = true
        override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) = Unit
        override suspend fun interruptOpenSessions(atMs: Long) = Unit
        override suspend fun detach(catalogBookIds: Set<String>) = Unit
        override suspend fun retainedBooks(): List<RecordBook> = emptyList()
        override suspend fun deleteRecords(recordBookId: String) = Unit
    }

    private data class SessionCall(val before: Long?, val limit: Int)
    private data class EventCall(val afterSequence: Long, val limit: Int)

    private fun session(id: String, ordinal: Long, interrupted: Boolean = false, navigationOnly: Boolean = false) =
        HistorySession(id, RECORD_BOOK_ID, ordinal, ordinal + 1L, interrupted, navigationOnly, ordinal)

    private fun event(id: String, sessionId: String, sequence: Long, kind: EventKind = EventKind.PAUSE) =
        HistoryEvent(id, sessionId, sequence, sequence, kind, position(sequence), null, null, OperationStatus.COMPLETED, null, null)

    private fun position(offset: Long) = SavedPosition(RECORD_BOOK_ID, "part", offset, offset, "layout")

    private companion object {
        const val RECORD_BOOK_ID = "record-book"
    }
}
