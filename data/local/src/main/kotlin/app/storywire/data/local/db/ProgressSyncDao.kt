package app.storywire.data.local.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class ProgressSyncSnapshot(
    @Embedded val sync: ProgressSyncEntity,
    val progressPositionMs: Long?,
    val progressIsComplete: Int?,
)

@Dao
interface ProgressSyncDao {
    @Query(
        """
        SELECT ps.*, p.positionMs AS progressPositionMs, p.isComplete AS progressIsComplete
        FROM progress_sync ps
        LEFT JOIN progress p ON p.bookId = ps.bookId
        WHERE ps.bookId = :bookId
        """,
    )
    fun observe(bookId: String): Flow<ProgressSyncSnapshot?>

    @Query(
        """
        SELECT ps.*, p.positionMs AS progressPositionMs, p.isComplete AS progressIsComplete
        FROM progress_sync ps
        LEFT JOIN progress p ON p.bookId = ps.bookId
        WHERE ps.bookId = :bookId
        """,
    )
    suspend fun snapshot(bookId: String): ProgressSyncSnapshot?

    @Query(
        """
        SELECT ps.*, p.positionMs AS progressPositionMs, p.isComplete AS progressIsComplete
        FROM progress_sync ps
        LEFT JOIN progress p ON p.bookId = ps.bookId
        WHERE ps.accountConnectionId = :connectionId AND ps.pendingPush = 1
        ORDER BY ps.bookId
        """,
    )
    fun observePendingForAccount(connectionId: String): Flow<List<ProgressSyncSnapshot>>

    @Query(
        """
        SELECT ps.*, p.positionMs AS progressPositionMs, p.isComplete AS progressIsComplete
        FROM progress_sync ps
        LEFT JOIN progress p ON p.bookId = ps.bookId
        WHERE ps.accountConnectionId = :connectionId AND ps.pendingPush = 1
        ORDER BY ps.bookId
        """,
    )
    suspend fun pendingForAccount(connectionId: String): List<ProgressSyncSnapshot>

    @Query("SELECT DISTINCT accountConnectionId FROM progress_sync WHERE pendingPush = 1")
    suspend fun pendingConnectionIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ProgressSyncEntity): Long

    @Query(
        """
        UPDATE progress_sync
        SET pendingPush = 1,
            pendingLocalUpdatedAtMs = :localUpdatedAtMs,
            lastError = NULL
        WHERE bookId = :bookId AND accountConnectionId = :connectionId
        """,
    )
    suspend fun updatePendingPush(bookId: String, connectionId: String, localUpdatedAtMs: Long): Int

    @Query(
        """
        UPDATE progress_sync
        SET lastSyncedPositionMs = :positionMs,
            lastSyncedIsComplete = :isComplete,
            lastSyncedAtMs = :syncedAtMs,
            pendingPush = CASE WHEN pendingLocalUpdatedAtMs IS :pushedLocalUpdatedAtMs THEN 0 ELSE pendingPush END,
            pendingLocalUpdatedAtMs = CASE WHEN pendingLocalUpdatedAtMs IS :pushedLocalUpdatedAtMs THEN NULL ELSE pendingLocalUpdatedAtMs END,
            conflictRemotePositionMs = NULL,
            conflictRemoteIsComplete = NULL,
            conflictRemoteUpdatedAtMs = NULL,
            lastError = NULL
        WHERE bookId = :bookId AND accountConnectionId = :connectionId
        """,
    )
    suspend fun updateSynced(
        bookId: String,
        connectionId: String,
        positionMs: Long,
        isComplete: Boolean,
        syncedAtMs: Long,
        pushedLocalUpdatedAtMs: Long?,
    ): Int

    @Query(
        """
        UPDATE progress_sync
        SET conflictRemotePositionMs = :remotePositionMs,
            conflictRemoteIsComplete = :remoteIsComplete,
            conflictRemoteUpdatedAtMs = :remoteUpdatedAtMs,
            lastError = NULL
        WHERE bookId = :bookId AND accountConnectionId = :connectionId
        """,
    )
    suspend fun updateConflict(
        bookId: String,
        connectionId: String,
        remotePositionMs: Long,
        remoteIsComplete: Boolean,
        remoteUpdatedAtMs: Long,
    ): Int

    @Query(
        """
        UPDATE progress_sync
        SET conflictRemotePositionMs = NULL,
            conflictRemoteIsComplete = NULL,
            conflictRemoteUpdatedAtMs = NULL
        WHERE bookId = :bookId
        """,
    )
    suspend fun clearConflict(bookId: String): Int

    @Query(
        """
        UPDATE progress_sync
        SET pendingPush = 0,
            pendingLocalUpdatedAtMs = NULL
        WHERE bookId = :bookId
        """,
    )
    suspend fun clearPending(bookId: String): Int

    @Query("UPDATE progress_sync SET lastError = :message WHERE bookId = :bookId")
    suspend fun updateError(bookId: String, message: String): Int

    @Query("UPDATE progress_sync SET lastError = NULL WHERE bookId = :bookId")
    suspend fun clearError(bookId: String): Int

    @Query(
        """
        UPDATE progress_sync
        SET pendingPush = 0,
            pendingLocalUpdatedAtMs = NULL,
            conflictRemotePositionMs = NULL,
            conflictRemoteIsComplete = NULL,
            conflictRemoteUpdatedAtMs = NULL,
            lastError = NULL
        WHERE accountConnectionId = :connectionId
        """,
    )
    suspend fun cancelForAccount(connectionId: String): Int

    @Query("DELETE FROM progress_sync WHERE accountConnectionId = :connectionId")
    suspend fun deleteForAccount(connectionId: String): Int
}
