package app.storywire.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Immutable ordered part snapshot encoded without resource locations or transport data. */
@Entity(
    tableName = "record_layouts",
    primaryKeys = ["recordBookId", "revision"],
    foreignKeys = [
        ForeignKey(
            entity = RecordBookEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordBookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("recordBookId")],
)
data class RecordLayoutEntity(
    val recordBookId: String,
    val revision: String,
    val partsEncoded: String,
)
