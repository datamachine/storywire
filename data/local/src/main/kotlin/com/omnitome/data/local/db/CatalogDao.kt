package com.omnitome.data.local.db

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
)

@Dao
interface CatalogDao {
    @Query("""
        SELECT b.id, b.lastPlayedAtMs, b.totalDurationMs AS durationMs, IFNULL(p.isComplete, 0) AS isComplete,
            IFNULL(p.positionMs > 0 OR p.partIndex > 0 OR p.partPositionMs > 0, 0) AS started,
            IFNULL(d.state = 'DOWNLOADED', 0) AS downloaded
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
        upsertBook(book)
        deletePartsForBook(book.id)
        deleteChaptersForBook(book.id)
        upsertParts(parts)
        upsertChapters(chapters)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM books WHERE id = :bookId)")
    suspend fun bookExists(bookId: String): Boolean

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
