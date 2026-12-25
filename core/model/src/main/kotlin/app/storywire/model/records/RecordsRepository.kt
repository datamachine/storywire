package app.storywire.model.records

import app.storywire.model.Book
import app.storywire.model.PlaybackProgress
import kotlinx.coroutines.flow.Flow

/** Persistence contract for device-owned bookmarks and listening history. */
interface RecordsRepository {
    suspend fun attach(book: Book): RecordBook
    /** Looks up a durable bookmark by its stable ID without relying on a Flow notification. */
    suspend fun bookmark(id: String): Bookmark? = null
    /** Looks up an existing personal record linked to a catalog book, without attaching metadata. */
    suspend fun recordBook(catalogBookId: String): RecordBook? = null
    suspend fun putBookmark(bookmark: Bookmark): Bookmark
    suspend fun deleteBookmark(id: String): Bookmark?
    fun bookmarks(recordBookId: String): Flow<List<Bookmark>>
    suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession>
    suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent>

    /** Returns the newest navigation/recovery operation for this personal record, if any. */
    suspend fun latestNavigation(recordBookId: String): HistoryEvent? = null

    /** Newest completed jumps for quick recovery, independent of session paging. */
    suspend fun recentJumps(recordBookId: String): List<HistoryEvent> = listOfNotNull(latestNavigation(recordBookId))

    /** Returns lifecycle events, moves, and the latest recorded point for each supplied session. */
    suspend fun sessionSummaryEvents(sessionIds: List<String>): Map<String, List<HistoryEvent>> = emptyMap()

    /** Loads a bounded newest-first page for one session. */
    suspend fun eventsBefore(sessionId: String, beforeSequence: Long?, limit: Int): List<HistoryEvent> = emptyList()

    suspend fun beginSession(session: HistorySession): Long
    suspend fun append(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean
    suspend fun finish(event: HistoryEvent, generation: Long, progress: PlaybackProgress?): Boolean
    suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean)
    suspend fun interruptOpenSessions(atMs: Long)
    suspend fun clearHistory(recordBookId: String): Long
    suspend fun detach(catalogBookIds: Set<String>)
    suspend fun retainedBooks(): List<RecordBook>
    suspend fun deleteRecords(recordBookId: String)
}
