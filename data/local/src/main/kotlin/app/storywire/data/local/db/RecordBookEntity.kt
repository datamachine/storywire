package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Device-owned book identity. The catalog link is deliberately nullable and is not a foreign key. */
@Entity(
    tableName = "record_books",
    indices = [Index(value = ["catalogBookId"], unique = true)],
)
data class RecordBookEntity(
    @PrimaryKey val id: String,
    val catalogBookId: String?,
    val title: String,
    val author: String?,
    val currentLayoutRevision: String,
    val historyGeneration: Long,
    val nextSessionOrdinal: Long,
    val legacyPartId: String?,
    val legacyOffsetMs: Long?,
    val legacyWholeBookMs: Long?,
    val legacyLayoutRevision: String?,
    val legacyUpdatedAtMs: Long?,
)
