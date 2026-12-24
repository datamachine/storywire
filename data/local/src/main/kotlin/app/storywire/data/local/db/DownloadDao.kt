package app.storywire.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Relation
import androidx.room.Embedded
import kotlinx.coroutines.flow.Flow

data class DownloadWithParts(
    @Embedded val download: DownloadBookEntity,
    @Relation(parentColumn = "bookId", entityColumn = "bookId") val parts: List<DownloadPartEntity>,
)

@Dao
interface DownloadDao {
    @Transaction
    suspend fun replaceManifest(download: DownloadBookEntity, parts: List<DownloadPartEntity>) {
        delete(download.bookId)
        upsertBook(download)
        upsertParts(parts)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBook(download: DownloadBookEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertParts(parts: List<DownloadPartEntity>)

    @Query("DELETE FROM download_parts WHERE bookId = :bookId")
    suspend fun deleteParts(bookId: String)

    @Transaction
    @Query("SELECT * FROM download_books ORDER BY updatedAtMs DESC")
    fun observeDownloads(): Flow<List<DownloadWithParts>>

    @Transaction
    @Query("SELECT * FROM download_books WHERE bookId = :bookId")
    suspend fun download(bookId: String): DownloadWithParts?

    @Transaction
    @Query("SELECT * FROM download_books WHERE bookId = :bookId")
    fun observeDownload(bookId: String): Flow<DownloadWithParts?>

    @Transaction
    @Query("SELECT * FROM download_parts WHERE bookId = :bookId ORDER BY partIndex")
    suspend fun parts(bookId: String): List<DownloadPartEntity>

    @Transaction
    @Query("SELECT * FROM download_books ORDER BY updatedAtMs DESC")
    suspend fun allDownloads(): List<DownloadWithParts>

    @Query("SELECT * FROM download_books WHERE accountConnectionId = :connectionId")
    suspend fun downloadsForAccount(connectionId: String): List<DownloadBookEntity>

    @Query(
        "UPDATE download_books SET state = :state, errorCategory = :errorCategory, " +
            "errorMessage = :errorMessage, updatedAtMs = :updatedAtMs " +
            "WHERE bookId = :bookId AND generation = :generation",
    )
    suspend fun updateState(
        bookId: String,
        generation: String,
        state: String,
        errorCategory: String?,
        errorMessage: String?,
        updatedAtMs: Long,
    ): Int

    @Query(
        "UPDATE download_parts SET bytesDownloaded = :bytes, etag = :etag, " +
            "lastModified = :lastModified WHERE bookId = :bookId AND sourcePartId = :partId " +
            "AND generation = :generation",
    )
    suspend fun updatePartProgress(
        bookId: String,
        partId: String,
        generation: String,
        bytes: Long,
        etag: String?,
        lastModified: String?,
    ): Int

    @Query(
        "UPDATE download_parts SET expectedBytes = :expectedBytes, etag = :etag, " +
            "lastModified = :lastModified WHERE bookId = :bookId AND sourcePartId = :partId " +
            "AND generation = :generation",
    )
    suspend fun updatePartMetadata(
        bookId: String,
        partId: String,
        generation: String,
        expectedBytes: Long,
        etag: String?,
        lastModified: String?,
    ): Int

    @Query(
        "UPDATE download_books SET bytesDownloaded = " +
            "(SELECT COALESCE(SUM(bytesDownloaded), 0) FROM download_parts WHERE bookId = :bookId), " +
            "totalBytes = (SELECT CASE WHEN COUNT(*) = COUNT(expectedBytes) " +
            "THEN SUM(expectedBytes) ELSE NULL END FROM download_parts WHERE bookId = :bookId), " +
            "completedParts = (SELECT COUNT(*) FROM download_parts WHERE bookId = :bookId AND complete = 1), " +
            "updatedAtMs = :updatedAtMs WHERE bookId = :bookId AND generation = :generation",
    )
    suspend fun recalculateProgress(bookId: String, generation: String, updatedAtMs: Long): Int

    @Query(
        "UPDATE download_parts SET bytesDownloaded = :bytes, complete = 1, sha256 = :sha256 " +
            "WHERE bookId = :bookId AND sourcePartId = :partId AND generation = :generation",
    )
    suspend fun markPartComplete(bookId: String, partId: String, generation: String, bytes: Long, sha256: String): Int

    @Query("DELETE FROM download_books WHERE bookId = :bookId")
    suspend fun delete(bookId: String)

    @Query("DELETE FROM download_books WHERE accountConnectionId = :connectionId")
    suspend fun deleteForAccount(connectionId: String)
}
