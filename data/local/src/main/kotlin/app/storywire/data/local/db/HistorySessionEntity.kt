package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "history_sessions",
    foreignKeys = [
        ForeignKey(
            entity = RecordBookEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordBookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("recordBookId"),
        Index(value = ["recordBookId", "sessionOrdinal"], unique = true),
    ],
)
data class HistorySessionEntity(
    @PrimaryKey val id: String,
    val recordBookId: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val interrupted: Boolean,
    val navigationOnly: Boolean,
    val sessionOrdinal: Long,
)
