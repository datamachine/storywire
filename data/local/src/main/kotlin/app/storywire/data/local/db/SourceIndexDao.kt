package app.storywire.data.local.db

import app.storywire.data.local.DeviceTitle
import app.storywire.data.local.LibraryGroup
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.storywire.model.source.RemoteBrowseFilter
import kotlinx.coroutines.flow.Flow

data class SourceIndexBookWithLibrary(
    @androidx.room.Embedded val book: SourceIndexBookEntity,
    val connectionName: String,
    val libraryName: String,
)

private const val ENABLED_BOOKS =
    "FROM source_index_books AS b " +
    "INNER JOIN source_index_libraries AS l ON " +
    "l.connectionId = b.connectionId AND l.userId = b.userId AND l.libraryId = b.libraryId " +
    "WHERE l.enabled = 1 " +
    "AND (:filterKind = 'all' OR " +
    "(:filterKind = 'connection' AND b.connectionId = :connectionId) OR " +
    "(:filterKind = 'library' AND b.connectionId = :connectionId " +
    "AND b.userId = :userId AND b.libraryId = :libraryId)) "

@Dao
interface SourceIndexDao {
    @Query("""
        SELECT id, title, author, seriesName, seriesPosition, coverUri FROM books AS t
        WHERE sourceConnectionId IS NULL OR (
            EXISTS (SELECT 1 FROM download_books WHERE bookId = t.id AND state = 'DOWNLOADED')
            AND NOT EXISTS (
                SELECT 1 FROM source_index_books b JOIN source_index_libraries l
                USING (connectionId, userId, libraryId)
                WHERE l.enabled = 1 AND b.connectionId = t.sourceConnectionId AND b.userId = t.sourceUserId
                AND b.libraryId = t.sourceLibraryId AND b.itemId = t.sourceItemId
            )
        )
        ORDER BY title COLLATE NOCASE
    """)
    fun deviceTitles(): Flow<List<DeviceTitle>>

    @Query("SELECT COALESCE(NULLIF(b.genres, ''), :fallback) " + ENABLED_BOOKS)
    fun genres(
        filterKind: String, connectionId: String?, userId: String?, libraryId: String?, fallback: String,
    ): Flow<List<String>>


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
            ENABLED_BOOKS +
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
        "SELECT TRIM(CASE WHEN :series THEN b.seriesName ELSE b.author END) AS name, COUNT(*) AS bookCount " +
            ENABLED_BOOKS +
            "AND TRIM(CASE WHEN :series THEN b.seriesName ELSE b.author END) <> '' " +
            "GROUP BY TRIM(CASE WHEN :series THEN b.seriesName ELSE b.author END) COLLATE NOCASE ORDER BY name COLLATE NOCASE",
    )
    fun groups(
        filterKind: String, connectionId: String?, userId: String?, libraryId: String?, series: Boolean,
    ): Flow<List<LibraryGroup>>

    @Query(
        "SELECT b.*, l.connectionName AS connectionName, l.name AS libraryName " +
            ENABLED_BOOKS +
            "AND CASE WHEN :genreFallback IS NULL THEN " +
            "TRIM(CASE WHEN :series THEN b.seriesName ELSE b.author END) = :groupName COLLATE NOCASE " +
            "ELSE instr(char(31) || lower(COALESCE(NULLIF(b.genres, ''), :genreFallback)) || char(31), " +
            "char(31) || lower(:groupName) || char(31)) > 0 END " +
            "ORDER BY b.seriesName IS NULL, b.seriesName COLLATE NOCASE, b.seriesPosition IS NULL, " +
            "b.seriesPosition, b.title COLLATE NOCASE, b.connectionId, b.userId, b.libraryId, b.itemId",
    )
    fun groupBooks(
        filterKind: String, connectionId: String?, userId: String?, libraryId: String?,
        series: Boolean, groupName: String, genreFallback: String?,
    ): Flow<List<SourceIndexBookWithLibrary>>

    @Query(
        "SELECT b.*, l.connectionName AS connectionName, l.name AS libraryName " +
            ENABLED_BOOKS +
            "AND ((:released AND b.releaseDate IS NOT NULL) OR (NOT :released AND b.sourceAddedAtSeconds IS NOT NULL)) " +
            "ORDER BY CASE WHEN :released THEN b.releaseDate END DESC, b.sourceAddedAtSeconds DESC, " +
            "b.title COLLATE NOCASE, b.connectionId, b.userId, b.libraryId, b.itemId LIMIT :limit",
    )
    fun recent(
        filterKind: String, connectionId: String?, userId: String?, libraryId: String?,
        released: Boolean, limit: Int,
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
