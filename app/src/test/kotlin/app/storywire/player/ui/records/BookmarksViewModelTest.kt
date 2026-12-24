package app.storywire.player.ui.records

import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackProgress
import app.storywire.model.records.Bookmark
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import app.storywire.model.records.SavedPosition
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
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
class BookmarksViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun saveOnlyReportsSuccessAfterSuspendedCaptureReturnsDurableBookmark() = runTest {
        val repository = FakeRecordsRepository()
        val savedBookmark = bookmark("saved", offsetMs = 4_000)
        val capture = DeferredCapture { repository.seed(RECORD_BOOK_ID, savedBookmark) }
        val vm = BookmarksViewModel(repository, capture, recordBookId = RECORD_BOOK_ID)

        val save = backgroundScope.launch { vm.saveCurrent("operation-1") }
        runCurrent()

        assertFalse(vm.uiState.value.bookmarkSaved)
        assertTrue(vm.uiState.value.isSaving)
        capture.complete(savedBookmark)
        runCurrent()
        save.join()

        assertTrue(vm.uiState.value.bookmarkSaved)
        assertEquals(savedBookmark, vm.uiState.value.savedBookmark)
        assertEquals(savedBookmark, vm.bookmarks.value.single())
    }

    @Test
    fun duplicatePendingSavesCallCaptureOnce() = runTest {
        val capture = DeferredCapture()
        val vm = BookmarksViewModel(FakeRecordsRepository(), capture, recordBookId = RECORD_BOOK_ID)

        val first = backgroundScope.launch { vm.saveCurrent("operation-1") }
        runCurrent()
        vm.saveCurrent("operation-2")

        assertEquals(1, capture.calls)
        capture.complete(bookmark("operation-1"))
        first.join()
    }

    @Test
    fun failedAcknowledgementRetriesOriginalOperationWithoutRecapturingPosition() = runTest {
        val saved = bookmark("operation-1", offsetMs = 8_000)
        val capture = FailingOnceCapture(saved)
        val repository = FakeRecordsRepository()
        val vm = BookmarksViewModel(repository, capture, recordBookId = RECORD_BOOK_ID)

        vm.saveCurrent("operation-1")
        assertFalse(vm.uiState.value.bookmarkSaved)
        assertEquals("operation-1", vm.retryOperationId)

        vm.saveCurrent("new-tap-operation")

        assertTrue(vm.uiState.value.bookmarkSaved)
        assertEquals(1, capture.calls)
        assertEquals(8_000L, capture.lastReturnedPosition)
    }

    @Test
    fun failedCaptureRetryReusesOriginalOperationId() = runTest {
        val capture = FailThenReturnCapture(bookmark("operation-1", offsetMs = 8_000))
        val vm = BookmarksViewModel(FakeRecordsRepository(), capture, recordBookId = RECORD_BOOK_ID)

        vm.saveCurrent("operation-1")
        assertFalse(vm.uiState.value.bookmarkSaved)
        vm.saveCurrent("new-tap-operation")

        assertTrue(vm.uiState.value.bookmarkSaved)
        assertEquals(listOf("operation-1", "operation-1"), capture.operationIds)
    }

    @Test
    fun editPreservesBookmarkIdentityAndPosition() = runTest {
        val original = bookmark("bookmark-1", offsetMs = 1_200)
        val repository = FakeRecordsRepository(original)
        val vm = BookmarksViewModel(repository, DeferredCapture(), recordBookId = RECORD_BOOK_ID)
        advanceUntilIdle()

        vm.edit(original.copy(title = "New title", note = "A note"))

        val edited = repository.bookmarks(RECORD_BOOK_ID).first().single()
        assertEquals(original.id, edited.id)
        assertEquals(original.position, edited.position)
        assertEquals(original.createdAtMs, edited.createdAtMs)
        assertEquals("New title", edited.title)
        assertEquals("A note", edited.note)
    }

    @Test
    fun deleteAndUndoRestoreOriginalBookmarkIdentityAndFields() = runTest {
        val original = bookmark("bookmark-1", offsetMs = 2_300)
        val repository = FakeRecordsRepository(original)
        val vm = BookmarksViewModel(repository, DeferredCapture(), recordBookId = RECORD_BOOK_ID)
        advanceUntilIdle()

        vm.delete(original.id)
        assertTrue(repository.bookmarks(RECORD_BOOK_ID).first().isEmpty())
        vm.undoDelete()

        assertEquals(original, repository.bookmarks(RECORD_BOOK_ID).first().single())
        assertEquals(original, vm.bookmarks.value.single())
    }

    @Test
    fun catalogBookAttachesAndObservesStablePersonalRecordId() = runTest {
        val repository = FakeRecordsRepository()
        val catalog = testBook("catalog-book")
        val personal = repository.attachResult.copy(catalogBookId = catalog.id)
        repository.attachResult = personal
        val saved = bookmark("bookmark-1").copy(position = bookmark("bookmark-1").position.copy(recordBookId = personal.id))
        repository.seed(personal.id, saved)

        val vm = BookmarksViewModel(repository, DeferredCapture(), catalogBook = catalog)
        advanceUntilIdle()

        assertEquals(listOf(saved), vm.bookmarks.value)
        assertEquals(1, repository.attachCalls)
        assertEquals(personal.id, vm.recordBookId.value)
    }

    @Test
    fun failedCatalogAttachmentRetainsLinkedRecordAndOriginalError() = runTest {
        val repository = FakeRecordsRepository()
        val catalog = testBook("catalog-book")
        val personal = repository.attachResult.copy(catalogBookId = catalog.id)
        val saved = bookmark("bookmark-1").copy(position = bookmark("bookmark-1").position.copy(recordBookId = personal.id))
        repository.attachFailure = IllegalStateException("catalog temporarily unavailable")
        repository.lookupResult = personal
        repository.seed(personal.id, saved)

        val vm = BookmarksViewModel(repository, DeferredCapture(), catalogBook = catalog)
        advanceUntilIdle()

        assertEquals(personal.id, vm.recordBookId.value)
        assertEquals(listOf(saved), vm.bookmarks.value)
        assertTrue(vm.recordState.value.isUnavailable)
        assertEquals("catalog temporarily unavailable", vm.recordState.value.attachmentError)
        assertEquals(personal, vm.recordState.value.recordBook)
    }

    @Test
    fun failedCatalogAttachmentWithoutLookupDoesNotInventPersonalId() = runTest {
        val repository = FakeRecordsRepository()
        val catalog = testBook("catalog-book")
        val retained = repository.attachResult.copy(id = "retained-book", catalogBookId = null)
        repository.retainedResult = listOf(retained)
        repository.attachFailure = IllegalStateException("catalog unavailable")

        val vm = BookmarksViewModel(repository, DeferredCapture(), catalogBook = catalog)
        advanceUntilIdle()

        assertNull(vm.recordBookId.value)
        assertTrue(vm.recordState.value.isUnavailable)
        assertEquals(catalog, vm.recordState.value.catalogBook)
        assertEquals("catalog unavailable", vm.recordState.value.attachmentError)
        assertEquals(listOf(retained), vm.recordState.value.retainedBooks)
    }

    @Test
    fun delayedBookmarkFlowDoesNotCauseDurableAcknowledgementToRecapture() = runTest {
        val saved = bookmark("operation-1", offsetMs = 9_000)
        val repository = DelayedBookmarkRepository(saved)
        val capture = GenericFailThenReturnCapture(saved)
        val vm = BookmarksViewModel(repository, capture, recordBookId = RECORD_BOOK_ID)

        vm.saveCurrent("operation-1")
        assertFalse(vm.uiState.value.bookmarkSaved)
        vm.saveCurrent("new-operation")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.bookmarkSaved)
        assertEquals(1, capture.calls)
        assertEquals(saved, vm.bookmarks.value.single())
    }

    @Test
    fun missingDeleteAndEditIdsDoNotCrash() = runTest {
        val vm = BookmarksViewModel(FakeRecordsRepository(), DeferredCapture(), recordBookId = RECORD_BOOK_ID)
        vm.delete("missing")
        vm.edit(bookmark("missing"))
        vm.undoDelete()
        assertNull(vm.uiState.value.deletedBookmark)
    }

    private class DeferredCapture(private val onComplete: (Bookmark) -> Unit = {}) : BookmarkCaptureController {
        private val result = CompletableDeferred<Bookmark>()
        var calls = 0
            private set

        override suspend fun captureBookmark(operationId: String): Bookmark {
            calls += 1
            return result.await()
        }

        fun complete(bookmark: Bookmark) {
            onComplete(bookmark)
            result.complete(bookmark)
        }
    }

    private class FailingOnceCapture(private val durableBookmark: Bookmark) : BookmarkCaptureController {
        var calls = 0
            private set
        var lastReturnedPosition: Long? = null
            private set

        override suspend fun captureBookmark(operationId: String): Bookmark {
            calls += 1
            lastReturnedPosition = durableBookmark.position.offsetMs
            if (calls == 1) throw BookmarkCaptureFailure("acknowledgement lost", durableBookmark)
            return durableBookmark
        }
    }

    private class FailThenReturnCapture(private val durableBookmark: Bookmark) : BookmarkCaptureController {
        val operationIds = mutableListOf<String>()

        override suspend fun captureBookmark(operationId: String): Bookmark {
            operationIds += operationId
            if (operationIds.size == 1) throw IllegalStateException("temporary failure")
            return durableBookmark
        }
    }

    private class GenericFailThenReturnCapture(private val durableBookmark: Bookmark) : BookmarkCaptureController {
        var calls = 0

        override suspend fun captureBookmark(operationId: String): Bookmark {
            calls += 1
            if (calls == 1) throw IllegalStateException("acknowledgement lost")
            return durableBookmark
        }
    }

    private open class FakeRecordsRepository(initial: Bookmark? = null) : RecordsRepository {
        private val values = linkedMapOf<String, MutableStateFlow<List<Bookmark>>>()
        var attachCalls = 0
        var attachFailure: Throwable? = null
        var lookupResult: RecordBook? = null
        var retainedResult: List<RecordBook> = emptyList()
        var attachResult = RecordBook(
            id = RECORD_BOOK_ID,
            catalogBookId = null,
            title = "Book",
            author = null,
            layout = MediaLayout("layout", emptyList()),
        )

        init {
            if (initial != null) seed(RECORD_BOOK_ID, initial)
        }

        fun seed(recordBookId: String, bookmark: Bookmark) {
            values.getOrPut(recordBookId) { MutableStateFlow(emptyList()) }.value = listOf(bookmark)
        }

        override suspend fun attach(book: Book): RecordBook {
            attachCalls += 1
            attachFailure?.let { throw it }
            return attachResult
        }

        override suspend fun recordBook(catalogBookId: String): RecordBook? = lookupResult

        override suspend fun bookmark(id: String): Bookmark? =
            values.values.asSequence().flatMap { it.value.asSequence() }.firstOrNull { it.id == id }

        override suspend fun putBookmark(bookmark: Bookmark): Bookmark {
            val state = values.getOrPut(bookmark.position.recordBookId) { MutableStateFlow(emptyList()) }
            state.value = state.value.filterNot { it.id == bookmark.id } + bookmark
            return bookmark
        }

        override suspend fun deleteBookmark(id: String): Bookmark? {
            var deleted: Bookmark? = null
            values.values.forEach { state ->
                val candidate = state.value.firstOrNull { it.id == id }
                if (candidate != null) {
                    deleted = candidate
                    state.value = state.value.filterNot { it.id == id }
                }
            }
            return deleted
        }

        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> =
            values.getOrPut(recordBookId) { MutableStateFlow(emptyList()) }

        override suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession> = emptyList()
        override suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent> = emptyList()
        override suspend fun beginSession(session: HistorySession): Long = 0L
        override suspend fun append(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean = true
        override suspend fun finish(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean = true
        override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) = Unit
        override suspend fun interruptOpenSessions(atMs: Long) = Unit
        override suspend fun clearHistory(recordBookId: String): Long = 0L
        override suspend fun detach(catalogBookIds: Set<String>) = Unit
        override suspend fun retainedBooks(): List<RecordBook> = retainedResult
        override suspend fun deleteRecords(recordBookId: String) = Unit
    }

    private class DelayedBookmarkRepository(private val durable: Bookmark) : FakeRecordsRepository() {
        override suspend fun bookmark(id: String): Bookmark? = durable.takeIf { it.id == id }

        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> = flow {
            emit(emptyList())
            kotlinx.coroutines.delay(10_000)
            emit(listOf(durable))
        }
    }

    private fun bookmark(id: String, offsetMs: Long = 500L) = Bookmark(
        id = id,
        position = SavedPosition(RECORD_BOOK_ID, "part-1", offsetMs, offsetMs, "layout"),
        title = null,
        note = null,
        createdAtMs = 10L,
        updatedAtMs = 10L,
    )

    private fun testBook(id: String) = Book(
        id = id,
        title = "Book",
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 0L,
        parts = emptyList(),
        chapters = emptyList<Chapter>(),
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )

    private companion object {
        const val RECORD_BOOK_ID = "personal-book"
    }
}
