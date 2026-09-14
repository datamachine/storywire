package com.omnitome.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.omnitome.model.source.RemoteBrowseFilter
import kotlinx.coroutines.flow.Flow

data class SourceIndexBookWithLibrary(
    @androidx.room.Embedded val book: SourceIndexBookEntity,
    val connectionName: String,
    val libraryName: String,
)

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

    fun observeCombined(
        filter: RemoteBrowseFilter,
        pattern: String?,
        offset: Int,
        limit: Int,
    ): Flow<List<SourceIndexBookWithLibrary>> = when (filter) {
        RemoteBrowseFilter.All -> observeCombinedRaw("all", null, null, null, pattern, offset, limit)
        is RemoteBrowseFilter.Connection -> observeCombinedRaw(
            "connection", filter.connectionId, null, null, pattern, offset, limit,
        )
        is RemoteBrowseFilter.Library -> observeCombinedRaw(
            "library",
            filter.key.account.connectionId,
            filter.key.account.userId,
            filter.key.libraryId,
            pattern,
            offset,
            limit,
        )
    }

    @Query(
        "SELECT b.*, l.connectionName AS connectionName, l.name AS libraryName " +
            "FROM source_index_books AS b " +
            "INNER JOIN source_index_libraries AS l ON " +
            "l.connectionId = b.connectionId AND l.userId = b.userId AND l.libraryId = b.libraryId " +
            "WHERE l.enabled = 1 " +
            "AND (:filterKind = 'all' OR " +
            "(:filterKind = 'connection' AND b.connectionId = :connectionId) OR " +
            "(:filterKind = 'library' AND b.connectionId = :connectionId " +
            "AND b.userId = :userId AND b.libraryId = :libraryId)) " +
            "AND (:pattern IS NULL OR b.searchText LIKE :pattern ESCAPE '\\') " +
            "ORDER BY LOWER(TRIM(b.title)), b.connectionId, b.userId, b.libraryId, b.itemId " +
            "LIMIT :limit OFFSET :offset",
    )
    fun observeCombinedRaw(
        filterKind: String,
        connectionId: String?,
        userId: String?,
        libraryId: String?,
        pattern: String?,
        offset: Int,
        limit: Int,
    ): Flow<List<SourceIndexBookWithLibrary>>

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

    @Query("DELETE FROM source_index_libraries WHERE connectionId = :connectionId")
    suspend fun deleteLibrariesForAccount(connectionId: String)

    @Transaction
    suspend fun deleteForAccount(connectionId: String) {
        deleteBooksForAccount(connectionId)
        deleteSyncForAccount(connectionId)
        deleteLibrariesForAccount(connectionId)
    }
}
