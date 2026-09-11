package com.omnitome.model.records

import com.omnitome.model.Book
import com.omnitome.model.PlaybackProgress
import kotlinx.coroutines.flow.Flow

/** Persistence contract for device-owned bookmarks and listening history. */
interface RecordsRepository {
    suspend fun attach(book: Book): RecordBook
    suspend fun putBookmark(bookmark: Bookmark): Bookmark
    suspend fun deleteBookmark(id: String): Bookmark?
    fun bookmarks(recordBookId: String): Flow<List<Bookmark>>
    suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession>
    suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent>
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
