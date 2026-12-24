package app.storywire.player.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.appViewModelFactory
import app.storywire.model.Book
import app.storywire.model.records.Bookmark
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi

/** Small app-side boundary around the service-owned, durable bookmark capture command. */
fun interface BookmarkCaptureController {
    suspend fun captureBookmark(operationId: String): Bookmark
}

/** Optional capture failure detail used when a service write completed but its acknowledgement was lost. */
class BookmarkCaptureFailure(
    message: String,
    val capturedBookmark: Bookmark? = null,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

fun interface BookmarkClock {
    fun nowMs(): Long
}

private val systemBookmarkClock = BookmarkClock { System.currentTimeMillis() }

data class BookmarksUiState(
    val isSaving: Boolean = false,
    val bookmarkSaved: Boolean = false,
    val savedBookmark: Bookmark? = null,
    val saveError: String? = null,
    val editError: String? = null,
    val deletedBookmark: Bookmark? = null,
)

/** Stable record context for both playable and temporarily unavailable catalog books. */
data class BookmarkRecordState(
    val catalogBook: Book? = null,
    val recordBook: RecordBook? = null,
    val retainedBooks: List<RecordBook> = emptyList(),
    val isUnavailable: Boolean = false,
    val attachmentError: String? = null,
)

/**
 * Application workflow for a book's personal bookmarks.
 *
 * [catalogBook] is only used to establish the stable personal record-book link. All subsequent
 * reads and writes use the personal ID returned by [RecordsRepository.attach].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksViewModel(
    private val recordsRepository: RecordsRepository,
    private val captureController: BookmarkCaptureController,
    recordBookId: String? = null,
    catalogBook: Book? = null,
    private val clock: BookmarkClock = systemBookmarkClock,
) : ViewModel() {

    private val selectedRecordBookId = MutableStateFlow(recordBookId)
    private val partOrder = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val _recordBookId = selectedRecordBookId.asStateFlow()
    val recordBookId: StateFlow<String?> = _recordBookId

    /** Bookmarks are observed from the durable repository and sorted by their saved coordinate. */
    val bookmarks: StateFlow<List<Bookmark>> = selectedRecordBookId
        .flatMapLatest { id ->
            if (id == null) emptyFlow() else recordsRepository.bookmarks(id)
        }
        .map { values -> values.sortedWith(bookmarkComparator(partOrder.value)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _uiState = MutableStateFlow(BookmarksUiState())
    val uiState: StateFlow<BookmarksUiState> = _uiState.asStateFlow()

    private val _recordState = MutableStateFlow(BookmarkRecordState(catalogBook = catalogBook))
    val recordState: StateFlow<BookmarkRecordState> = _recordState.asStateFlow()

    /** Alias useful to callers that snapshot the complete UI state as `ui`. */
    val ui: StateFlow<BookmarksUiState> = uiState

    private val saveGuard = Any()
    private var savePending = false
    private var retainedOperationId: String? = null
    private var retainedBookmark: Bookmark? = null
    private var deletedBookmark: Bookmark? = null

    /** The operation ID a failed save will retry, or null after a successful save. */
    val retryOperationId: String?
        get() = synchronized(saveGuard) { retainedOperationId }

    /** A durable result recovered while acknowledging a failed capture, if one was available. */
    val retryBookmark: Bookmark?
        get() = synchronized(saveGuard) { retainedBookmark }

    init {
        if (catalogBook != null) {
            viewModelScope.launch {
                try {
                    val personal = recordsRepository.attach(catalogBook)
                    partOrder.value = personal.layout.parts.mapIndexed { index, part -> part.id to index }.toMap()
                    selectedRecordBookId.value = personal.id
                    _recordState.value = BookmarkRecordState(
                        catalogBook = catalogBook,
                        recordBook = personal,
                    )
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    val linked = try {
                        recordsRepository.recordBook(catalogBook.id)
                    } catch (lookupError: Throwable) {
                        if (lookupError is CancellationException) throw lookupError
                        null
                    }
                    val retained = try {
                        recordsRepository.retainedBooks()
                    } catch (lookupError: Throwable) {
                        if (lookupError is CancellationException) throw lookupError
                        emptyList()
                    }
                    if (linked != null) {
                        partOrder.value = linked.layout.parts.mapIndexed { index, part -> part.id to index }.toMap()
                        selectedRecordBookId.value = linked.id
                    }
                    _recordState.value = BookmarkRecordState(
                        catalogBook = catalogBook,
                        recordBook = linked,
                        retainedBooks = retained,
                        isUnavailable = true,
                        attachmentError = error.message ?: "Book records are unavailable",
                    )
                    _uiState.update {
                        it.copy(saveError = error.message ?: "Book records are unavailable")
                    }
                }
            }
        }
    }

    /**
     * Captures exactly once while pending. A retry uses the original operation ID; if the service
     * had already written a bookmark, the retained result is acknowledged without another capture.
     */
    suspend fun saveCurrent(operationId: String) {
        require(operationId.isNotBlank()) { "Bookmark operation ID must not be blank" }

        val operation: String
        val retrying: Boolean
        synchronized(saveGuard) {
            if (savePending) return
            savePending = true
            retrying = retainedOperationId != null
            operation = retainedOperationId ?: operationId
        }
        _uiState.update { it.copy(isSaving = true, bookmarkSaved = false, saveError = null) }

        try {
            val recovered = if (retrying) {
                retainedBookmark ?: findPersisted(operation)
            } else {
                null
            }
            val result = recovered ?: captureController.captureBookmark(operation)
            synchronized(saveGuard) {
                retainedOperationId = null
                retainedBookmark = null
            }
            _uiState.update { it.copy(isSaving = false, bookmarkSaved = true, savedBookmark = result, saveError = null) }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val captured = (error as? BookmarkCaptureFailure)?.capturedBookmark
                ?: findPersisted(operation)
            synchronized(saveGuard) {
                retainedOperationId = operation
                retainedBookmark = captured
            }
            _uiState.update {
                it.copy(
                    isSaving = false,
                    bookmarkSaved = false,
                    saveError = error.message ?: "Could not save bookmark",
                )
            }
        } finally {
            synchronized(saveGuard) { savePending = false }
        }
    }

    fun dismissSavedMessage() {
        _uiState.update { it.copy(bookmarkSaved = false) }
    }

    /** Updates only editable fields; the durable identity and coordinate always come from storage. */
    suspend fun edit(bookmark: Bookmark) {
        val existing = bookmarks.value.firstOrNull { it.id == bookmark.id }
        if (existing == null) {
            _uiState.update { it.copy(editError = "Bookmark is no longer available") }
            return
        }
        try {
            recordsRepository.putBookmark(
                existing.copy(
                    title = bookmark.title,
                    note = bookmark.note,
                    updatedAtMs = clock.nowMs(),
                ),
            )
            _uiState.update { it.copy(editError = null) }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            _uiState.update { it.copy(editError = error.message ?: "Could not edit bookmark") }
        }
    }

    /** Deletes through the repository and retains the returned full value for one immediate Undo. */
    suspend fun delete(id: String) {
        try {
            val removed = recordsRepository.deleteBookmark(id) ?: return
            deletedBookmark = removed
            _uiState.update { it.copy(deletedBookmark = removed, editError = null) }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            _uiState.update { it.copy(editError = error.message ?: "Could not delete bookmark") }
        }
    }

    /** Restores the exact bookmark returned by delete, including its ID, position, and timestamps. */
    suspend fun undoDelete() {
        val removed = deletedBookmark ?: return
        try {
            recordsRepository.putBookmark(removed)
            deletedBookmark = null
            _uiState.update { it.copy(deletedBookmark = null, editError = null) }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            _uiState.update { it.copy(editError = error.message ?: "Could not restore bookmark") }
        }
    }

    private suspend fun findPersisted(operationId: String): Bookmark? {
        val id = selectedRecordBookId.value ?: return null
        return try {
            recordsRepository.bookmark(operationId)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            null
        }
    }

    companion object {
        fun factory(recordBookId: String) = appViewModelFactory { container ->
            BookmarksViewModel(
                recordsRepository = container.recordsRepository,
                captureController = BookmarkCaptureController { id ->
                    container.playbackController.captureBookmark(id)
                },
                recordBookId = recordBookId,
            )
        }

        fun factory(book: Book) = appViewModelFactory { container ->
            BookmarksViewModel(
                recordsRepository = container.recordsRepository,
                captureController = BookmarkCaptureController { id ->
                    container.playbackController.captureBookmark(id)
                },
                catalogBook = book,
            )
        }
    }
}

private fun bookmarkComparator(partOrder: Map<String, Int>): Comparator<Bookmark> = Comparator { left, right ->
    val leftWhole = left.position.wholeBookMs
    val rightWhole = right.position.wholeBookMs
    val coordinate = if (leftWhole != null && rightWhole != null) {
        compareValues(leftWhole, rightWhole)
    } else {
        compareValues(
            partOrder[left.position.partId] ?: Int.MAX_VALUE,
            partOrder[right.position.partId] ?: Int.MAX_VALUE,
        ).takeIf { it != 0 }
            ?: compareValues(left.position.partId, right.position.partId).takeIf { it != 0 }
            ?: compareValues(left.position.offsetMs, right.position.offsetMs)
    }
    if (coordinate != 0) coordinate else compareValues(left.id, right.id)
}
