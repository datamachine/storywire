package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "progress_sync",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("accountConnectionId")],
)
data class ProgressSyncEntity(
    @PrimaryKey val bookId: String,
    val accountConnectionId: String,
    val lastSyncedPositionMs: Long?,
    val lastSyncedIsComplete: Boolean?,
    val lastSyncedAtMs: Long?,
    val pendingPush: Boolean,
    val pendingLocalUpdatedAtMs: Long?,
    val conflictRemotePositionMs: Long?,
    val conflictRemoteIsComplete: Boolean?,
    val conflictRemoteUpdatedAtMs: Long?,
    val lastError: String?,
)
