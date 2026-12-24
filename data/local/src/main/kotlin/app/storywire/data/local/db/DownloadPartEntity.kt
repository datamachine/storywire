package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "download_parts",
    primaryKeys = ["bookId", "sourcePartId"],
    foreignKeys = [
        ForeignKey(
            entity = DownloadBookEntity::class,
            parentColumns = ["bookId"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId"), Index("generation")],
)
data class DownloadPartEntity(
    val bookId: String,
    val generation: String,
    val sourcePartId: String,
    val partIndex: Int,
    val expectedBytes: Long?,
    val etag: String?,
    val lastModified: String?,
    val relativePath: String,
    val bytesDownloaded: Long,
    val complete: Boolean,
    val sha256: String?,
)
