package app.storywire.data.local.records

import app.storywire.data.local.db.BookmarkEntity
import app.storywire.data.local.db.HistoryEventEntity
import app.storywire.data.local.db.HistorySessionEntity
import app.storywire.data.local.db.RecordBookEntity
import app.storywire.data.local.db.RecordLayoutEntity
import app.storywire.data.local.db.RecordsDao
import app.storywire.model.records.EventKind
import app.storywire.model.records.OperationStatus

/** Snapshot mapping deliberately selects only portable personal-record columns. */
internal suspend fun RecordsDao.readArchiveSnapshot(recordBookId: String?): ArchiveDocument {
    val books = archiveBooks(recordBookId)
    val layouts = archiveLayouts(recordBookId)
    val bookmarks = archiveBookmarks(recordBookId)
    val sessions = archiveSessions(recordBookId)
    val events = archiveEvents(recordBookId)
    return ArchiveDocument(
        books = books.map(RecordBookEntity::toArchive),
        layouts = layouts.map(RecordLayoutEntity::toArchive),
        bookmarks = bookmarks.map(BookmarkEntity::toArchive),
        sessions = sessions.map(HistorySessionEntity::toArchive),
        events = events.map(HistoryEventEntity::toArchive),
    )
}

private fun RecordBookEntity.toArchive() = ArchiveBook(
    id = id,
    catalogBookId = catalogBookId,
    title = title,
    author = author,
    currentLayoutRevision = currentLayoutRevision,
    legacyRecovery = if (
        legacyPartId != null && legacyOffsetMs != null && legacyLayoutRevision != null && legacyUpdatedAtMs != null
    ) {
        ArchiveLegacyRecovery(
            ArchivePosition(id, legacyPartId, legacyOffsetMs, legacyWholeBookMs, legacyLayoutRevision),
            legacyUpdatedAtMs,
        )
    } else {
        null
    },
)

private fun RecordLayoutEntity.toArchive() = ArchiveLayout(
    recordBookId = recordBookId,
    revision = revision,
    parts = decodeParts(partsEncoded),
)

private fun BookmarkEntity.toArchive() = ArchiveBookmark(
    id = id,
    position = ArchivePosition(recordBookId, partId, offsetMs, wholeBookMs, layoutRevision),
    title = title,
    note = note,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
)

private fun HistorySessionEntity.toArchive() = ArchiveSession(
    id = id,
    recordBookId = recordBookId,
    startedAtMs = startedAtMs,
    endedAtMs = endedAtMs,
    interrupted = interrupted,
    navigationOnly = navigationOnly,
    sessionOrdinal = sessionOrdinal,
)

private fun HistoryEventEntity.toArchive() = ArchiveEvent(
    id = id,
    sessionId = sessionId,
    sequence = sequence,
    atMs = atMs,
    kind = EventKind.valueOf(kind),
    origin = ArchivePosition(originRecordBookId, originPartId, originOffsetMs, originWholeBookMs, originLayoutRevision),
    requested = requestedPosition(),
    actual = actualPosition(),
    status = OperationStatus.valueOf(status),
    reason = reason,
    relatedEventId = relatedEventId,
)

private fun HistoryEventEntity.requestedPosition(): ArchivePosition? = archivePosition(
    requestedRecordBookId, requestedPartId, requestedOffsetMs, requestedWholeBookMs, requestedLayoutRevision,
)

private fun HistoryEventEntity.actualPosition(): ArchivePosition? = archivePosition(
    actualRecordBookId, actualPartId, actualOffsetMs, actualWholeBookMs, actualLayoutRevision,
)

private fun archivePosition(
    recordBookId: String?,
    partId: String?,
    offsetMs: Long?,
    wholeBookMs: Long?,
    layoutRevision: String?,
): ArchivePosition? {
    if (recordBookId == null && partId == null && offsetMs == null && wholeBookMs == null && layoutRevision == null) {
        return null
    }
    return ArchivePosition(
        requireNotNull(recordBookId), requireNotNull(partId), requireNotNull(offsetMs), wholeBookMs,
        requireNotNull(layoutRevision),
    )
}

private fun decodeParts(encoded: String): List<ArchivePart> = buildList {
    var cursor = 0
    while (cursor < encoded.length) {
        val lengthEnd = encoded.indexOf(':', cursor)
        require(lengthEnd > cursor) { "Malformed record layout" }
        val length = encoded.substring(cursor, lengthEnd).toIntOrNull()
            ?: throw IllegalArgumentException("Malformed record layout")
        require(length >= 0) { "Malformed record layout" }
        val idStart = lengthEnd + 1
        val idEnd = idStart + length
        require(idEnd < encoded.length && encoded[idEnd] == ':') { "Malformed record layout" }
        val durationEnd = encoded.indexOf(';', idEnd + 1)
        require(durationEnd >= 0) { "Malformed record layout" }
        val token = encoded.substring(idEnd + 1, durationEnd)
        val duration = when {
            token == "u" -> null
            token.startsWith('d') -> token.substring(1).toLongOrNull()
                ?: throw IllegalArgumentException("Malformed record layout")
            else -> throw IllegalArgumentException("Malformed record layout")
        }
        add(ArchivePart(encoded.substring(idStart, idEnd), duration))
        cursor = durationEnd + 1
    }
}
