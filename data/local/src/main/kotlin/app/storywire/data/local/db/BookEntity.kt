package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String?,
    val seriesName: String?,
    val seriesPosition: Double?,
    val description: String?,
    val coverUri: String?,
    val totalDurationMs: Long,
    val addedAtMs: Long,
    val lastPlayedAtMs: Long?,
    val sourceConnectionId: String? = null,
    val sourceUserId: String? = null,
    val sourceLibraryId: String? = null,
    val sourceItemId: String? = null,
)
