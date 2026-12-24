package app.storywire.data.local.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.OperationStatus

/** The complete, portable v1 personal-record archive. */
data class ArchiveDocument(
    val format: String = ArchiveDocument.FORMAT,
    val version: Int = ArchiveDocument.VERSION,
    val books: List<ArchiveBook> = emptyList(),
    val layouts: List<ArchiveLayout> = emptyList(),
    val bookmarks: List<ArchiveBookmark> = emptyList(),
    val sessions: List<ArchiveSession> = emptyList(),
    val events: List<ArchiveEvent> = emptyList(),
) {
    companion object {
        const val FORMAT = "storywire-records"
        const val VERSION = 1
    }
}

data class ArchiveBook(
    val id: String,
    val catalogBookId: String?,
    val title: String,
    val author: String?,
    val currentLayoutRevision: String,
    val legacyRecovery: ArchiveLegacyRecovery? = null,
)

data class ArchiveLegacyRecovery(
    val position: ArchivePosition,
    val updatedAtMs: Long,
)

data class ArchiveLayout(
    val recordBookId: String,
    val revision: String,
    val parts: List<ArchivePart>,
)

data class ArchivePart(
    val id: String,
    val durationMs: Long?,
)

data class ArchivePosition(
    val recordBookId: String,
    val partId: String,
    val offsetMs: Long,
    val wholeBookMs: Long?,
    val layoutRevision: String,
)

data class ArchiveBookmark(
    val id: String,
    val position: ArchivePosition,
    val title: String?,
    val note: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

data class ArchiveSession(
    val id: String,
    val recordBookId: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val interrupted: Boolean,
    val navigationOnly: Boolean,
    val sessionOrdinal: Long,
)

data class ArchiveEvent(
    val id: String,
    val sessionId: String,
    val sequence: Long,
    val atMs: Long,
    val kind: EventKind,
    val origin: ArchivePosition,
    val requested: ArchivePosition?,
    val actual: ArchivePosition?,
    val status: OperationStatus,
    val reason: String?,
    val relatedEventId: String?,
)
