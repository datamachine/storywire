package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.Index

/**
 * Offline projection of a discovered remote library. Configuration remains the authority for
 * [enabled]; this table only lets cached results retain labels while the server is unavailable.
 */
@Entity(
    tableName = "source_index_libraries",
    primaryKeys = ["connectionId", "userId", "libraryId"],
    indices = [Index(value = ["enabled", "connectionId", "userId", "libraryId"])],
)
data class SourceIndexLibraryEntity(
    val connectionId: String,
    val userId: String,
    val libraryId: String,
    val name: String,
    val connectionName: String,
    val enabled: Boolean,
    val discoveredAtMs: Long,
)
