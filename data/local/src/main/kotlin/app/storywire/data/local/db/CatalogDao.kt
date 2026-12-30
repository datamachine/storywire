package app.storywire.data.local.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class BookWithRelations(
    @Embedded val book: BookEntity,
    @Relation(parentColumn = "id", entityColumn = "bookId") val parts: List<BookPartEntity>,
    @Relation(parentColumn = "id", entityColumn = "bookId") val chapters: List<ChapterEntity>,
    @Relation(parentColumn = "id", entityColumn = "bookId") val progress: List<ProgressEntity>,
)

data class ListeningState(
    val id: String,
    val lastPlayedAtMs: Long?,
    val durationMs: Long,
    val isComplete: Boolean,
    val started: Boolean,
    val downloaded: Boolean,
    val positionMs: Long = 0L,
    val addedAtMs: Long = 0L,
    val connectionId: String? = null,
)

data class ListeningEvent(
    val sessionId: String,
    val catalogId: String?,
    val recordId: String,
    val title: String,
    val author: String?,
    val atMs: Long,
    val kind: String,
    val originMs: Long?,
    val actualMs: Long?,
    val status: String,
)

@Dao
interface CatalogDao {
    @Query("""
        SELECT e.sessionId, r.catalogBookId AS catalogId, r.id AS recordId, r.title, r.author,
            e.atMs, e.kind, e.originWholeBookMs AS originMs, e.actualWholeBookMs AS actualMs, e.status
        FROM history_events e JOIN history_sessions s ON e.sessionId = s.id
        JOIN record_books r ON r.id = s.recordBookId
        WHERE s.navigationOnly = 0 AND (s.endedAtMs IS NULL OR s.endedAtMs >= :since OR s.startedAtMs >= :since)
        ORDER BY e.sessionId, e.sequence
    """)
    fun listeningEvents(since: Long): Flow<List<ListeningEvent>>


    @Query("""
        SELECT b.id, b.lastPlayedAtMs, b.totalDurationMs AS durationMs, IFNULL(p.isComplete, 0) AS isComplete,
            IFNULL(p.positionMs > 0 OR p.partIndex > 0 OR p.partPositionMs > 0, 0) AS started,
            IFNULL(d.state = 'DOWNLOADED', 0) AS downloaded,
            IFNULL(p.positionMs, 0) AS positionMs, b.addedAtMs, d.accountConnectionId AS connectionId
        FROM books b LEFT JOIN progress p ON b.id = p.bookId LEFT JOIN download_books d ON b.id = d.bookId
    """)
    fun listeningStates(): Flow<List<ListeningState>>


    @Transaction
    suspend fun saveAggregate(book: BookEntity, parts: List<BookPartEntity>, chapters: List<ChapterEntity>) {
        upsertBook(book)
        upsertParts(parts)
        upsertChapters(chapters)
    }

    @Transaction
    suspend fun replaceAggregate(book: BookEntity, parts: List<BookPartEntity>, chapters: List<ChapterEntity>) {
        val keepEmbedded = chapters.isEmpty() && parts.size == 1 &&
            bookWithRelations(book.id)?.parts?.singleOrNull() == parts.single()
        upsertBook(book)
        deletePartsForBook(book.id)
        if (!keepEmbedded) deleteChaptersForBook(book.id)
        upsertParts(parts)
        upsertChapters(chapters)
    }

    /** A late track callback must not overwrite catalog chapters or recreate a removed book. */
    @Transaction
    suspend fun cacheEmbeddedChapters(part: BookPartEntity, chapters: List<ChapterEntity>) {
        val current = bookWithRelations(part.bookId) ?: return
        if (current.parts.singleOrNull() != part || current.chapters.isNotEmpty()) return
        upsertChapters(chapters)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE id = :bookId)")
    suspend fun bookExists(bookId: String): Boolean

    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    suspend fun progressForBook(bookId: String): ProgressEntity?

    /** A server pull must not replace a seek committed since the merge decision. */
    @Transaction
    suspend fun applyServerProgress(expected: ProgressEntity?, progress: ProgressEntity): Boolean {
        if (!bookExists(progress.bookId) || progressForBook(progress.bookId) != expected) return false
        upsertProgress(progress)
        return true
    }

    @Transaction
    suspend fun saveProgressIfPresent(progress: ProgressEntity) {
        if (bookExists(progress.bookId)) upsertProgress(progress)
    }

    @Query("SELECT DISTINCT bookId FROM book_parts WHERE resourceUri IN (:uris)")
    suspend fun booksForResources(uris: List<String>): List<String>

    @Query("SELECT id FROM books WHERE sourceConnectionId = :connectionId")
    suspend fun booksForSource(connectionId: String): List<String>

    @Query("SELECT id FROM books WHERE sourceConnectionId = :connectionId")
    fun observeImportedSourceIds(connectionId: String): Flow<List<String>>

    @Query("SELECT id FROM books WHERE sourceConnectionId IS NOT NULL")
    fun observeSourceBookIds(): Flow<List<String>>

    @Query("SELECT id FROM books WHERE sourceConnectionId = :connectionId")
    fun observeSourceBookIds(connectionId: String): Flow<List<String>>

    @Query("DELETE FROM books WHERE sourceConnectionId = :connectionId")
    suspend fun deleteBooksForSource(connectionId: String)

    @Query("DELETE FROM books WHERE sourceConnectionId = :connectionId AND id NOT IN (:preservedBookIds)")
    suspend fun deleteBooksForSourceExcept(connectionId: String, preservedBookIds: List<String>)

    @Query("DELETE FROM book_parts WHERE bookId = :bookId")
    suspend fun deletePartsForBook(bookId: String)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteChaptersForBook(bookId: String)
    @Transaction
    @Query("SELECT * FROM books ORDER BY addedAtMs DESC")
    fun observeBooksWithRelations(): Flow<List<BookWithRelations>>

    @Query("SELECT coverUri FROM books WHERE id = :bookId")
    suspend fun coverUri(bookId: String): String?

    @Transaction
    @Query("SELECT * FROM books WHERE id = :bookId")
    suspend fun bookWithRelations(bookId: String): BookWithRelations?

    @Upsert
    suspend fun upsertBook(book: BookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParts(parts: List<BookPartEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChapters(chapters: List<ChapterEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(progress: ProgressEntity)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBook(bookId: String)

    @Query("UPDATE books SET lastPlayedAtMs = :timestampMs WHERE id = :bookId")
    suspend fun touchLastPlayed(bookId: String, timestampMs: Long)

    @Query("SELECT lastActiveAtMs FROM context_rewind_state WHERE bookId = :bookId")
    suspend fun contextRewindLastActiveAt(bookId: String): Long?

    @Transaction
    suspend fun touchContextRewind(bookId: String, timestampMs: Long) {
        if (bookExists(bookId)) upsertContextRewind(ContextRewindEntity(bookId, timestampMs))
    }

    @Upsert
    suspend fun upsertContextRewind(state: ContextRewindEntity)

    @Query("DELETE FROM books")
    suspend fun deleteAllBooks()
}
