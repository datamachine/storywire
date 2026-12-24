package app.storywire.data.local.db

import androidx.room.Entity

@Entity(
    tableName = "source_index_sync",
    primaryKeys = ["connectionId", "userId", "libraryId"],
)
data class SourceIndexSyncEntity(
    val connectionId: String,
    val userId: String,
    val libraryId: String,
    val lastSuccessAtMs: Long,
)
