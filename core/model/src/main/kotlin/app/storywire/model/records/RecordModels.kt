package app.storywire.model.records

data class Bookmark(
    val id: String,
    val position: SavedPosition,
    val title: String?,
    val note: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

enum class EventKind { START, RESUME, PAUSE, STOP, COMPLETE, SEEK, RECOVERY, CHECKPOINT }

enum class OperationStatus { PENDING, COMPLETED, FAILED, INTERRUPTED }

data class HistoryEvent(
    val id: String,
    val sessionId: String,
    val sequence: Long,
    val atMs: Long,
    val kind: EventKind,
    val origin: SavedPosition,
    val requested: SavedPosition?,
    val actual: SavedPosition?,
    val status: OperationStatus,
    val reason: String?,
    val relatedEventId: String?,
)

data class HistorySession(
    val id: String,
    val recordBookId: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val interrupted: Boolean,
    val navigationOnly: Boolean,
    val sessionOrdinal: Long = 0L,
)

/** A resume coordinate created before event history existed; UIs should label it accordingly. */
data class LegacyRecoveryPoint(
    val position: SavedPosition,
    val updatedAtMs: Long,
)

data class RecordBook(
    val id: String,
    val catalogBookId: String?,
    val title: String,
    val author: String?,
    val layout: MediaLayout,
    val legacyRecovery: LegacyRecoveryPoint? = null,
)
