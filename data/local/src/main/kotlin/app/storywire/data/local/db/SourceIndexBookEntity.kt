package app.storywire.data.local.db

import androidx.room.Entity

@Entity(
    tableName = "source_index_books",
    primaryKeys = ["connectionId", "userId", "libraryId", "itemId"],
)
data class SourceIndexBookEntity(
    val connectionId: String,
    val userId: String,
    val libraryId: String,
    val itemId: String,
    val title: String,
    val author: String?,
    val seriesName: String?,
    val seriesPosition: Double?,
    val tags: String,
    val searchText: String,
    val indexedAtMs: Long,
    val sourceAddedAtSeconds: Long? = null,
    val releaseDate: String? = null,
    val genres: String? = null,
    val narrators: String? = null,
    val collections: String? = null,
    val durationMs: Long? = null,
    val releaseYear: Int? = null,
)
