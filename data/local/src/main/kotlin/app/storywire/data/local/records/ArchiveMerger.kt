package app.storywire.data.local.records

import androidx.room.withTransaction
import app.storywire.data.local.db.BookmarkEntity
import app.storywire.data.local.db.HistoryEventEntity
import app.storywire.data.local.db.HistorySessionEntity
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.data.local.db.RecordBookEntity
import app.storywire.data.local.db.RecordLayoutEntity
import app.storywire.model.records.OperationStatus

/**
 * Merges a validated archive into the device-owned records database. The merge is deliberately
 * independent of catalog/progress/playback state: an archive can only add or reconcile records.
 */
class ArchiveMerger(private val database: StorywireDatabase) {
    private val records = database.recordsDao()

    suspend fun merge(
        document: ArchiveDocument,
        bookmarkChoices: Map<String, BookmarkConflictChoice> = emptyMap(),
    ): ArchiveReport = database.withTransaction {
        ArchiveValidator.validate(document)

        val localBooks = records.recordBooks().associateBy { it.id }
        val localLayouts = records.layoutsForArchive().associateBy { it.recordBookId to it.revision }
        val localBookmarks = records.bookmarksForArchive().associateBy { it.id }
        val localSessions = records.sessionsForArchive().associateBy { it.id }
        val localEvents = records.eventsForArchive().associateBy { it.id }
        val localEventSequences = records.eventsForArchive().associateBy { it.sessionId to it.sequence }

        // Complete the immutable preflight before writing anything. This is what makes a single
        // bad event/session reject an otherwise valid archive without partial writes.
        var immutableConflicts = 0L
        document.layouts.forEach { layout ->
            val existing = localLayouts[layout.recordBookId to layout.revision]
            if (existing != null && existing.partsEncoded != layout.toEntity().partsEncoded) immutableConflicts++
        }
        document.sessions.forEach { session ->
            val existing = localSessions[session.id] ?: return@forEach
            if (!existing.sameIdentityAs(session)) immutableConflicts++
            else if (existing.endedAtMs != null && session.endedAtMs != null &&
                existing.endedAtMs != session.endedAtMs
            ) immutableConflicts++
            else if (existing.endedAtMs == null && session.endedAtMs != null &&
                !hasCompatibleTerminalEvidence(session, document.events)
            ) immutableConflicts++
        }
        document.events.forEach { event ->
            val existing = localEvents[event.id]
            val sequenceOwner = localEventSequences[event.sessionId to event.sequence]
            if (existing == null) {
                if (sequenceOwner != null && sequenceOwner.id != event.id) immutableConflicts++
            } else if (!existing.sameIdentityAs(event)) {
                immutableConflicts++
            } else when {
                // A pending operation may be finalized once, but only with the same operation
                // identity and (if locally observed) the same destination.
                existing.status == OperationStatus.PENDING.name && event.status == OperationStatus.COMPLETED ->
                    if (existing.actualPosition() != null && existing.actualPosition() != event.actual) immutableConflicts++
                existing.status == OperationStatus.PENDING.name && event.status == OperationStatus.PENDING ->
                    if (existing != event.toEntity()) immutableConflicts++
                existing.status == OperationStatus.COMPLETED.name && event.status == OperationStatus.COMPLETED ->
                    if (existing != event.toEntity()) immutableConflicts++
                existing.status == event.status.name ->
                    if (existing != event.toEntity()) immutableConflicts++
            }
        }
        document.bookmarks.forEach { bookmark ->
            val existing = localBookmarks[bookmark.id]
            if (existing == null) {
                // A choice means this bookmark existed when the stage was reviewed. Treat a
                // subsequent deletion as a renewed conflict, not permission to re-import it.
                if (bookmarkChoices.containsKey(bookmark.id)) immutableConflicts++
                return@forEach
            }
            if (!existing.sameCaptureAs(bookmark)) immutableConflicts++
            else if (existing.editableDiffers(bookmark)) {
                val choice = bookmarkChoices[bookmark.id]
                val expected = choice?.expected
                // Choices are made against a concrete local snapshot. If the bookmark changed
                // after that choice (or no choice was made), reject before writing any row.
                if (choice == null || expected == null || existing != expected) immutableConflicts++
            }
        }
        if (immutableConflicts > 0L) {
            return@withTransaction ArchiveReport(conflicting = immutableConflicts)
        }

        var added = 0L
        var unchanged = 0L
        var conflicting = 0L
        var unmatched = 0L
        val importedBookIds = document.books.filter { it.id !in localBooks }.map { it.id }.toSet()
        unmatched += importedBookIds.size.toLong()

        document.books.forEach { book ->
            val local = localBooks[book.id]
            if (local == null) {
                records.insertRecordBook(book.toEntity())
                added++
            } else if (local.title != book.title || local.author != book.author ||
                local.currentLayoutRevision != book.currentLayoutRevision
            ) {
                // Metadata is only a suggestion. Do not silently replace local catalog-facing
                // values (or its current layout) during an archive merge.
                added++
            } else {
                unchanged++
            }
        }
        document.layouts.forEach { layout ->
            val existing = localLayouts[layout.recordBookId to layout.revision]
            if (existing == null) {
                records.insertLayout(layout.toEntity())
                added++
            } else {
                unchanged++
            }
        }

        // Session ordinals belong to this installation. Imported ordinals are retained only in
        // the document; each new local session receives the next local ordinal.
        val nextOrdinals = HashMap<String, Long>()
        localBooks.values.forEach { nextOrdinals[it.id] = it.nextSessionOrdinal }
        document.books.filter { it.id !in localBooks }.forEach { nextOrdinals[it.id] = 1L }
        document.sessions.forEach { session ->
            val existing = localSessions[session.id]
            if (existing == null) {
                val ordinal = nextOrdinals[session.recordBookId] ?: 1L
                require(ordinal > 0L && ordinal < Long.MAX_VALUE) { "Session ordinal exhausted" }
                records.insertSession(session.toEntity(ordinal))
                nextOrdinals[session.recordBookId] = ordinal + 1L
                added++
            } else {
                val shouldClose = existing.endedAtMs == null && session.endedAtMs != null
                if (shouldClose) {
                    records.updateSessionClosure(session.id, session.endedAtMs, existing.interrupted || session.interrupted)
                    added++
                } else {
                    unchanged++
                }
            }
        }
        nextOrdinals.forEach { (bookId, next) ->
            if (next != localBooks[bookId]?.nextSessionOrdinal) records.setNextSessionOrdinal(bookId, next)
        }

        document.events.forEach { event ->
            val existing = localEvents[event.id]
            if (existing == null) {
                records.insertEvent(event.toEntity())
                added++
            } else if (existing.status == OperationStatus.PENDING.name &&
                event.status == OperationStatus.COMPLETED
            ) {
                records.updateEvent(event.toEntity())
                added++
            } else {
                unchanged++
            }
        }

        document.bookmarks.forEach { bookmark ->
            val existing = localBookmarks[bookmark.id]
            if (existing == null) {
                records.putBookmark(bookmark.toEntity())
                added++
            } else if (existing.editableDiffers(bookmark)) {
                val choice = bookmarkChoices[bookmark.id]
                val expected = choice?.expected
                val changedSinceChoice = expected != null && existing != expected
                if (changedSinceChoice) {
                    // Covered by preflight; retain a defensive guard if this code is changed.
                    conflicting++
                } else if (choice?.useImported == true) {
                    records.updateBookmarkMetadata(bookmark.id, bookmark.title, bookmark.note, bookmark.updatedAtMs)
                    added++
                } else if (choice == null) {
                    // Covered by preflight; retain a defensive guard if this code is changed.
                    conflicting++
                } else {
                    unchanged++
                }
            } else {
                unchanged++
            }
        }
        ArchiveReport(added, unchanged, conflicting, unmatched)
    }

    private fun hasCompatibleTerminalEvidence(session: ArchiveSession, events: List<ArchiveEvent>): Boolean =
        events.any {
            it.sessionId == session.id && it.atMs <= requireNotNull(session.endedAtMs) &&
                it.status != OperationStatus.PENDING && (it.actual != null || it.kind.name == "STOP" || it.kind.name == "COMPLETE")
        }
}

/** Captured local value used to make an explicit bookmark choice safe across a staged commit. */
data class BookmarkConflictChoice(val useImported: Boolean, val expected: BookmarkEntity?)

private fun ArchiveBook.toEntity() = RecordBookEntity(
    id = id,
    // Never restore a source/account link from an archive. Linking is an explicit later action.
    catalogBookId = null,
    title = title,
    author = author,
    currentLayoutRevision = currentLayoutRevision,
    historyGeneration = 0L,
    nextSessionOrdinal = 1L,
    legacyPartId = legacyRecovery?.position?.partId,
    legacyOffsetMs = legacyRecovery?.position?.offsetMs,
    legacyWholeBookMs = legacyRecovery?.position?.wholeBookMs,
    legacyLayoutRevision = legacyRecovery?.position?.layoutRevision,
    legacyUpdatedAtMs = legacyRecovery?.updatedAtMs,
)

private fun ArchiveLayout.toEntity() = RecordLayoutEntity(
    recordBookId = recordBookId,
    revision = revision,
    partsEncoded = parts.joinToString("") { part ->
        "${part.id.length}:${part.id}:${part.durationMs?.let { "d$it" } ?: "u"};"
    },
)

private fun ArchiveSession.toEntity(ordinal: Long) = HistorySessionEntity(
    id, recordBookId, startedAtMs, endedAtMs, interrupted, navigationOnly, ordinal,
)

private fun ArchiveEvent.toEntity() = HistoryEventEntity(
    id = id,
    sessionId = sessionId,
    sequence = sequence,
    atMs = atMs,
    kind = kind.name,
    originRecordBookId = origin.recordBookId,
    originPartId = origin.partId,
    originOffsetMs = origin.offsetMs,
    originWholeBookMs = origin.wholeBookMs,
    originLayoutRevision = origin.layoutRevision,
    requestedRecordBookId = requested?.recordBookId,
    requestedPartId = requested?.partId,
    requestedOffsetMs = requested?.offsetMs,
    requestedWholeBookMs = requested?.wholeBookMs,
    requestedLayoutRevision = requested?.layoutRevision,
    actualRecordBookId = actual?.recordBookId,
    actualPartId = actual?.partId,
    actualOffsetMs = actual?.offsetMs,
    actualWholeBookMs = actual?.wholeBookMs,
    actualLayoutRevision = actual?.layoutRevision,
    status = status.name,
    reason = reason,
    relatedEventId = relatedEventId,
)

private fun ArchiveBookmark.toEntity() = BookmarkEntity(
    id, position.recordBookId, position.partId, position.offsetMs, position.wholeBookMs,
    position.layoutRevision, title, note, createdAtMs, updatedAtMs,
)

private fun BookmarkEntity.sameCaptureAs(other: ArchiveBookmark): Boolean =
    recordBookId == other.position.recordBookId && partId == other.position.partId &&
        offsetMs == other.position.offsetMs && wholeBookMs == other.position.wholeBookMs &&
        layoutRevision == other.position.layoutRevision && createdAtMs == other.createdAtMs

private fun BookmarkEntity.editableDiffers(other: ArchiveBookmark): Boolean =
    title != other.title || note != other.note || updatedAtMs != other.updatedAtMs

private fun HistorySessionEntity.sameIdentityAs(other: ArchiveSession): Boolean =
    id == other.id && recordBookId == other.recordBookId && startedAtMs == other.startedAtMs &&
        navigationOnly == other.navigationOnly

private fun HistoryEventEntity.sameIdentityAs(other: ArchiveEvent): Boolean =
    id == other.id && sessionId == other.sessionId && sequence == other.sequence && atMs == other.atMs &&
        kind == other.kind.name && originPosition() == other.origin && requestedPosition() == other.requested &&
        relatedEventId == other.relatedEventId

private fun HistoryEventEntity.originPosition() = ArchivePosition(
    originRecordBookId, originPartId, originOffsetMs, originWholeBookMs, originLayoutRevision,
)

private fun HistoryEventEntity.requestedPosition(): ArchivePosition? = archivePosition(
    requestedRecordBookId, requestedPartId, requestedOffsetMs, requestedWholeBookMs, requestedLayoutRevision,
)

private fun HistoryEventEntity.actualPosition(): ArchivePosition? = archivePosition(
    actualRecordBookId, actualPartId, actualOffsetMs, actualWholeBookMs, actualLayoutRevision,
)

private fun archivePosition(book: String?, part: String?, offset: Long?, whole: Long?, revision: String?): ArchivePosition? {
    if (book == null && part == null && offset == null && whole == null && revision == null) return null
    return ArchivePosition(requireNotNull(book), requireNotNull(part), requireNotNull(offset), whole, requireNotNull(revision))
}
