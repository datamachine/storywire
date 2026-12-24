package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "book_parts",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class BookPartEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val title: String,
    val partIndex: Int,
    val durationMs: Long,
    /** "LOCAL" or "REMOTE". */
    val resourceKind: String,
    val resourceUri: String,
    val resourceHeadersJson: String?,
)
