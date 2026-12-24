package app.storywire.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordsDao {
    /** Rows used by archive export. The nullable selector is evaluated in one Room transaction. */
    @Query("SELECT * FROM record_books WHERE (:recordBookId IS NULL OR id = :recordBookId) ORDER BY id")
    suspend fun archiveBooks(recordBookId: String?): List<RecordBookEntity>

    @Query("SELECT * FROM record_layouts WHERE (:recordBookId IS NULL OR recordBookId = :recordBookId) ORDER BY recordBookId, revision")
    suspend fun archiveLayouts(recordBookId: String?): List<RecordLayoutEntity>

    @Query("SELECT * FROM bookmarks WHERE (:recordBookId IS NULL OR recordBookId = :recordBookId) ORDER BY recordBookId, createdAtMs, id")
    suspend fun archiveBookmarks(recordBookId: String?): List<BookmarkEntity>

    @Query("SELECT * FROM history_sessions WHERE (:recordBookId IS NULL OR recordBookId = :recordBookId) ORDER BY recordBookId, sessionOrdinal, id")
    suspend fun archiveSessions(recordBookId: String?): List<HistorySessionEntity>

    @Query(
        """
        SELECT history_events.* FROM history_events
        INNER JOIN history_sessions ON history_sessions.id = history_events.sessionId
        WHERE (:recordBookId IS NULL OR history_sessions.recordBookId = :recordBookId)
        ORDER BY history_sessions.recordBookId, history_events.sessionId, history_events.sequence, history_events.id
        """,
    )
    suspend fun archiveEvents(recordBookId: String?): List<HistoryEventEntity>

    @Query("SELECT * FROM record_books WHERE id = :id")
    suspend fun recordBook(id: String): RecordBookEntity?

    @Query("SELECT * FROM record_books ORDER BY id")
    suspend fun recordBooks(): List<RecordBookEntity>

    @Query("SELECT * FROM record_books WHERE catalogBookId = :catalogBookId")
    suspend fun recordBookByCatalogId(catalogBookId: String): RecordBookEntity?

    @Query("SELECT * FROM record_links WHERE recordBookId = :recordBookId")
    suspend fun recordLinkForRecord(recordBookId: String): RecordLinkEntity?

    @Query("SELECT * FROM record_links WHERE catalogBookId = :catalogBookId")
    suspend fun recordLinkForCatalog(catalogBookId: String): RecordLinkEntity?

    @Query("SELECT * FROM record_books WHERE catalogBookId IS NULL ORDER BY title COLLATE NOCASE, id")
    suspend fun retainedRecordBooks(): List<RecordBookEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecordBook(book: RecordBookEntity): Long

    @Query(
        """
        UPDATE record_books
        SET title = :title, author = :author, currentLayoutRevision = :layoutRevision
        WHERE id = :id
        """,
    )
    suspend fun updateAttachedBook(id: String, title: String, author: String?, layoutRevision: String)

    @Query("UPDATE record_books SET catalogBookId = NULL WHERE catalogBookId IN (:catalogBookIds)")
    suspend fun detach(catalogBookIds: Set<String>)

    /** Associates a retained personal record with a catalog book after explicit validation. */
    @Query(
        "UPDATE record_books SET catalogBookId = :catalogBookId " +
            "WHERE id = :recordBookId AND catalogBookId IS NULL",
    )
    suspend fun associateCatalogBook(recordBookId: String, catalogBookId: String): Int

    /** Replaces a stale catalog association after the caller has validated a new explicit link. */
    @Query("UPDATE record_books SET catalogBookId = :catalogBookId WHERE id = :recordBookId")
    suspend fun replaceCatalogBookAssociation(recordBookId: String, catalogBookId: String): Int

    @Query("DELETE FROM record_books WHERE id = :recordBookId")
    suspend fun deleteRecordBook(recordBookId: String)

    @androidx.room.Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRecordLink(link: RecordLinkEntity)

    @Query("DELETE FROM record_links WHERE recordBookId = :recordBookId")
    suspend fun deleteRecordLink(recordBookId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLayout(layout: RecordLayoutEntity): Long

    @Query("SELECT * FROM record_layouts WHERE recordBookId = :recordBookId AND revision = :revision")
    suspend fun layout(recordBookId: String, revision: String): RecordLayoutEntity?

    @Query("SELECT * FROM record_layouts WHERE recordBookId = :recordBookId ORDER BY revision")
    suspend fun layouts(recordBookId: String): List<RecordLayoutEntity>

    @Query("SELECT * FROM record_layouts ORDER BY recordBookId, revision")
    suspend fun layoutsForArchive(): List<RecordLayoutEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putBookmark(bookmark: BookmarkEntity)

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    suspend fun bookmark(id: String): BookmarkEntity?

    @Query("SELECT * FROM bookmarks ORDER BY id")
    suspend fun bookmarksForArchive(): List<BookmarkEntity>

    @Query("UPDATE bookmarks SET title = :title, note = :note, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateBookmarkMetadata(id: String, title: String?, note: String?, updatedAtMs: Long): Int

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: String)

    @Query(
        """
        SELECT * FROM bookmarks
        WHERE recordBookId = :recordBookId
        ORDER BY createdAtMs DESC, id
        """,
    )
    fun bookmarks(recordBookId: String): Flow<List<BookmarkEntity>>

    @Query(
        """
        SELECT * FROM history_sessions
        WHERE recordBookId = :recordBookId
          AND (:before IS NULL OR sessionOrdinal < :before)
        ORDER BY sessionOrdinal DESC
        LIMIT :limit
        """,
    )
    suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySessionEntity>

    @Query("SELECT * FROM history_sessions WHERE id = :id")
    suspend fun session(id: String): HistorySessionEntity?

    @Query("SELECT * FROM history_sessions ORDER BY id")
    suspend fun sessionsForArchive(): List<HistorySessionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSession(session: HistorySessionEntity): Long

    @Query("UPDATE record_books SET nextSessionOrdinal = :next WHERE id = :recordBookId")
    suspend fun setNextSessionOrdinal(recordBookId: String, next: Long)

    @Query("UPDATE history_sessions SET endedAtMs = :endedAtMs, interrupted = :interrupted WHERE id = :sessionId")
    suspend fun updateSessionClosure(sessionId: String, endedAtMs: Long, interrupted: Boolean): Int

    @Query(
        """
        UPDATE history_sessions
        SET endedAtMs = :atMs, interrupted = :interrupted
        WHERE id = :sessionId AND endedAtMs IS NULL
        """,
    )
    suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean)

    @Query(
        """
        UPDATE history_events
        SET status = 'INTERRUPTED'
        WHERE status = 'PENDING'
          AND sessionId IN (SELECT id FROM history_sessions WHERE endedAtMs IS NULL)
        """,
    )
    suspend fun interruptPendingEvents()

    @Query(
        """
        UPDATE history_sessions
        SET endedAtMs = :atMs, interrupted = 1
        WHERE endedAtMs IS NULL
        """,
    )
    suspend fun interruptOpenSessions(atMs: Long)

    @Query(
        """
        SELECT record_books.historyGeneration FROM record_books
        INNER JOIN history_sessions ON history_sessions.recordBookId = record_books.id
        WHERE history_sessions.id = :sessionId
        """,
    )
    suspend fun historyGenerationForSession(sessionId: String): Long?

    @Query("UPDATE record_books SET historyGeneration = historyGeneration + 1 WHERE id = :recordBookId")
    suspend fun incrementHistoryGeneration(recordBookId: String): Int

    @Query("DELETE FROM history_sessions WHERE recordBookId = :recordBookId")
    suspend fun deleteSessions(recordBookId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: HistoryEventEntity): Long

    @Update
    suspend fun updateEvent(event: HistoryEventEntity): Int

    @Query("SELECT * FROM history_events WHERE id = :id")
    suspend fun event(id: String): HistoryEventEntity?

    @Query("SELECT * FROM history_events WHERE sessionId = :sessionId AND sequence = :sequence")
    suspend fun eventAtSequence(sessionId: String, sequence: Long): HistoryEventEntity?

    @Query("SELECT * FROM history_events ORDER BY id")
    suspend fun eventsForArchive(): List<HistoryEventEntity>

    @Query(
        """
        SELECT * FROM history_events
        WHERE sessionId = :sessionId AND sequence > :afterSequence
        ORDER BY sequence
        LIMIT :limit
        """,
    )
    suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEventEntity>

    @Query(
        """
        SELECT history_events.* FROM history_events
        INNER JOIN history_sessions ON history_sessions.id = history_events.sessionId
        WHERE history_sessions.recordBookId = :recordBookId
          AND history_events.kind IN ('SEEK', 'RECOVERY')
        ORDER BY history_sessions.sessionOrdinal DESC, history_events.sequence DESC
        LIMIT 1
        """,
    )
    suspend fun latestNavigation(recordBookId: String): HistoryEventEntity?

    @Query(
        """
        SELECT e.* FROM history_events e
        JOIN history_sessions s ON s.id = e.sessionId
        WHERE s.recordBookId = :recordBookId
          AND e.kind IN ('SEEK', 'RECOVERY') AND e.status = 'COMPLETED'
          AND COALESCE(e.reason, '') != 'context_rewind'
          AND (e.actualPartId != e.originPartId OR e.actualOffsetMs / 1000 != e.originOffsetMs / 1000)
        ORDER BY s.sessionOrdinal DESC, e.sequence DESC
        LIMIT 5
        """,
    )
    suspend fun recentJumps(recordBookId: String): List<HistoryEventEntity>

    @Query(
        """
        SELECT candidate.* FROM history_events candidate
        WHERE candidate.sessionId IN (:sessionIds)
          AND (
            candidate.sequence = (
              SELECT MIN(firstEvent.sequence) FROM history_events firstEvent
              WHERE firstEvent.sessionId = candidate.sessionId
            )
            OR candidate.sequence = (
              SELECT MAX(newest.sequence) FROM history_events newest
              WHERE newest.sessionId = candidate.sessionId
                AND (
                  newest.kind IN ('SEEK', 'RECOVERY')
                  OR (newest.status = 'COMPLETED' AND newest.kind IN ('START', 'RESUME', 'PAUSE', 'STOP', 'COMPLETE', 'CHECKPOINT'))
                )
            )
          )
        ORDER BY candidate.sessionId, candidate.sequence
        """,
    )
    suspend fun sessionSummaryEvents(sessionIds: List<String>): List<HistoryEventEntity>

    @Query(
        """
        SELECT * FROM history_events
        WHERE sessionId = :sessionId
          AND (:beforeSequence IS NULL OR sequence < :beforeSequence)
        ORDER BY sequence DESC
        LIMIT :limit
        """,
    )
    suspend fun eventsBefore(sessionId: String, beforeSequence: Long?, limit: Int): List<HistoryEventEntity>

}
