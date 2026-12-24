package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = RecordBookEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordBookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["recordBookId", "createdAtMs"])],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val recordBookId: String,
    val partId: String,
    val offsetMs: Long,
    val wholeBookMs: Long?,
    val layoutRevision: String,
    val title: String?,
    val note: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)
