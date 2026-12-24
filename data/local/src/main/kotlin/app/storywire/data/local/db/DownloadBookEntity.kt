package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "download_books",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("state"), Index("accountConnectionId")],
)
data class DownloadBookEntity(
    @PrimaryKey val bookId: String,
    val accountConnectionId: String,
    val generation: String,
    val state: String,
    val networkPolicy: String,
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val completedParts: Int,
    val totalParts: Int,
    val errorCategory: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)
