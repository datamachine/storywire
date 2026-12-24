package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "history_events",
    foreignKeys = [
        ForeignKey(
            entity = HistorySessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("sessionId"),
        Index(value = ["sessionId", "sequence"], unique = true),
        Index("relatedEventId"),
    ],
)
data class HistoryEventEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val sequence: Long,
    val atMs: Long,
    val kind: String,
    val originRecordBookId: String,
    val originPartId: String,
    val originOffsetMs: Long,
    val originWholeBookMs: Long?,
    val originLayoutRevision: String,
    val requestedRecordBookId: String?,
    val requestedPartId: String?,
    val requestedOffsetMs: Long?,
    val requestedWholeBookMs: Long?,
    val requestedLayoutRevision: String?,
    val actualRecordBookId: String?,
    val actualPartId: String?,
    val actualOffsetMs: Long?,
    val actualWholeBookMs: Long?,
    val actualLayoutRevision: String?,
    val status: String,
    val reason: String?,
    val relatedEventId: String?,
)
