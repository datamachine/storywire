package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

@Entity(
    tableName = "progress",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ProgressEntity(
    @PrimaryKey val bookId: String,
    val positionMs: Long,
    val durationMs: Long,
    val isComplete: Boolean,
    val updatedAtMs: Long,
    val partIndex: Int? = null,
    val partPositionMs: Long? = null,
)
