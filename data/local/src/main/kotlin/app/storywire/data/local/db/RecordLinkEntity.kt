package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** An explicit user-approved mapping from an imported personal record to a catalog book. */
@Entity(
    tableName = "record_links",
    foreignKeys = [
        ForeignKey(
            entity = RecordBookEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordBookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["catalogBookId"], unique = true)],
)
data class RecordLinkEntity(
    @PrimaryKey val recordBookId: String,
    val catalogBookId: String,
    val sourceRevision: String,
    val targetRevision: String,
    /** Canonical length-prefixed source-part to target-part mapping. */
    val partMappingEncoded: String,
)
