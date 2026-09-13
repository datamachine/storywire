package com.omnitome.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceIndexDao {
    @Query(
        "SELECT * FROM source_index_books WHERE connectionId = :connectionId AND userId = :userId " +
            "AND libraryId = :libraryId ORDER BY title COLLATE NOCASE ASC",
    )
    fun observeLibrary(connectionId: String, userId: String, libraryId: String): Flow<List<SourceIndexBookEntity>>

    @Query(
        "SELECT * FROM source_index_books WHERE connectionId = :connectionId AND userId = :userId " +
            "AND libraryId = :libraryId AND searchText LIKE :pattern ESCAPE '\\' " +
            "ORDER BY title COLLATE NOCASE ASC",
    )
    fun search(
        connectionId: String,
        userId: String,
        libraryId: String,
        pattern: String,
    ): Flow<List<SourceIndexBookEntity>>

    @Query(
        "SELECT lastSuccessAtMs FROM source_index_sync WHERE connectionId = :connectionId " +
            "AND userId = :userId AND libraryId = :libraryId",
    )
    suspend fun lastSuccessAtMs(connectionId: String, userId: String, libraryId: String): Long?

    @Transaction
    suspend fun replaceLibrary(books: List<SourceIndexBookEntity>, sync: SourceIndexSyncEntity) {
        deleteLibrary(sync.connectionId, sync.userId, sync.libraryId)
        insertBooks(books)
        upsertSync(sync)
    }

    @Query(
        "DELETE FROM source_index_books WHERE connectionId = :connectionId " +
            "AND userId = :userId AND libraryId = :libraryId",
    )
    suspend fun deleteLibrary(connectionId: String, userId: String, libraryId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooks(books: List<SourceIndexBookEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSync(sync: SourceIndexSyncEntity)

    @Query("DELETE FROM source_index_books WHERE connectionId = :connectionId")
    suspend fun deleteBooksForAccount(connectionId: String)

    @Query("DELETE FROM source_index_sync WHERE connectionId = :connectionId")
    suspend fun deleteSyncForAccount(connectionId: String)

    @Transaction
    suspend fun deleteForAccount(connectionId: String) {
        deleteBooksForAccount(connectionId)
        deleteSyncForAccount(connectionId)
    }
}
