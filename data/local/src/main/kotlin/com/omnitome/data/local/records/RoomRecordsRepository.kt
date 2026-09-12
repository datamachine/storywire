package com.omnitome.data.local.records

import androidx.room.withTransaction
import com.omnitome.data.local.CatalogMapper
import com.omnitome.data.local.db.BookmarkEntity
import com.omnitome.data.local.db.HistoryEventEntity
import com.omnitome.data.local.db.HistorySessionEntity
import com.omnitome.data.local.db.OmnitomeDatabase
import com.omnitome.data.local.db.RecordBookEntity
import com.omnitome.data.local.db.RecordLayoutEntity
import com.omnitome.model.Book
import com.omnitome.model.BookMath
import com.omnitome.model.PlaybackProgress
import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.EventKind
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.HistorySession
import com.omnitome.model.records.LayoutPart
import com.omnitome.model.records.LegacyRecoveryPoint
import com.omnitome.model.records.MediaLayout
import com.omnitome.model.records.OperationStatus
import com.omnitome.model.records.PositionResolution
import com.omnitome.model.records.PositionResolver
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.RecordsRepository
import com.omnitome.model.records.SavedPosition
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Room-backed device-owned bookmark and listening-history store. */
class RoomRecordsRepository(
    private val database: OmnitomeDatabase,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) : RecordsRepository {
    private val records = database.recordsDao()
    private val catalog = database.catalogDao()

    override suspend fun attach(book: Book): RecordBook = database.withTransaction {
        val layout = book.recordLayout()
        val existing = records.recordBookByCatalogId(book.id)
        val entity = if (existing != null) {
            records.updateAttachedBook(existing.id, book.title, book.author, layout.revision)
            existing.copy(
                title = book.title,
                author = book.author,
                currentLayoutRevision = layout.revision,
            )
        } else {
            createRecordBook(book, layout)
        }
        putLayout(entity.id, layout)
        entity.toDomain(layout)
    }

    override suspend fun bookmark(id: String): Bookmark? = records.bookmark(id)?.toDomain()

    override suspend fun recordBook(catalogBookId: String): RecordBook? = database.withTransaction {
        val entity = records.recordBookByCatalogId(catalogBookId) ?: return@withTransaction null
        val layout = records.layout(entity.id, entity.currentLayoutRevision)
            ?: return@withTransaction null
        entity.toDomain(layout.toDomain())
    }

    override suspend fun putBookmark(bookmark: Bookmark): Bookmark = database.withTransaction {
        validatePosition(bookmark.position)
        require(records.recordBook(bookmark.position.recordBookId) != null) { "Unknown record book" }
        require(positionIsStored(bookmark.position)) { "Position is not present in its audio layout" }
        val entity = bookmark.toEntity()
        val existing = records.bookmark(bookmark.id)
        require(existing == null || existing.sameCaptureAs(entity)) {
            "Bookmark coordinates and creation identity are immutable"
        }
        records.putBookmark(entity)
        bookmark
    }

    override suspend fun deleteBookmark(id: String): Bookmark? = database.withTransaction {
        val bookmark = records.bookmark(id) ?: return@withTransaction null
        records.deleteBookmark(id)
        bookmark.toDomain()
    }

    override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> =
        records.bookmarks(recordBookId).map { rows -> rows.map(BookmarkEntity::toDomain) }

    override suspend fun sessions(
        recordBookId: String,
        before: Long?,
        limit: Int,
    ): List<HistorySession> {
        require(limit > 0) { "limit must be positive" }
        return records.sessions(recordBookId, before, limit).map(HistorySessionEntity::toDomain)
    }

    override suspend fun events(
        sessionId: String,
        afterSequence: Long,
        limit: Int,
    ): List<HistoryEvent> {
        require(limit > 0) { "limit must be positive" }
        return records.events(sessionId, afterSequence, limit).map(HistoryEventEntity::toDomain)
    }

    override suspend fun latestNavigation(recordBookId: String): HistoryEvent? =
        records.latestNavigation(recordBookId)?.toDomain()

    override suspend fun sessionSummaryEvents(sessionIds: List<String>): Map<String, List<HistoryEvent>> {
        if (sessionIds.isEmpty()) return emptyMap()
        return records.sessionSummaryEvents(sessionIds.distinct()).map(HistoryEventEntity::toDomain).groupBy { it.sessionId }
    }

    override suspend fun eventsBefore(
        sessionId: String,
        beforeSequence: Long?,
        limit: Int,
    ): List<HistoryEvent> {
        require(limit > 0) { "limit must be positive" }
        require(beforeSequence == null || beforeSequence > 0L) { "beforeSequence must be positive" }
        return records.eventsBefore(sessionId, beforeSequence, limit).map(HistoryEventEntity::toDomain)
    }

    override suspend fun eventAtOrBefore(sessionId: String, atMs: Long): HistoryEvent? {
        require(atMs >= 0L) { "atMs must not be negative" }
        return records.eventAtOrBefore(sessionId, atMs)?.toDomain()
    }

    override suspend fun beginSession(session: HistorySession): Long = database.withTransaction {
        val book = requireNotNull(records.recordBook(session.recordBookId)) { "Unknown record book" }
        val existing = records.session(session.id)
        if (existing != null) {
            require(existing.sameIdentityAs(session)) { "Session ID already has different content" }
            return@withTransaction book.historyGeneration
        }

        val ordinal = book.nextSessionOrdinal
        require(ordinal > 0L && ordinal < Long.MAX_VALUE) { "Session ordinal exhausted" }
        val inserted = records.insertSession(session.toEntity(ordinal))
        require(inserted != -1L) { "Session ordinal or ID already exists" }
        records.setNextSessionOrdinal(book.id, ordinal + 1L)
        book.historyGeneration
    }

    override suspend fun append(
        event: HistoryEvent,
        generation: Long,
        progress: PlaybackProgress?,
    ): Boolean = database.withTransaction {
        if (records.historyGenerationForSession(event.sessionId) != generation) {
            return@withTransaction false
        }
        val session = records.session(event.sessionId) ?: return@withTransaction false
        if (!event.belongsTo(session.recordBookId)) return@withTransaction false
        val recordBook = records.recordBook(session.recordBookId) ?: return@withTransaction false
        if (progress != null && progress.bookId != recordBook.catalogBookId) {
            return@withTransaction false
        }
        event.positions().forEach { position ->
            validatePosition(position)
            if (!positionIsStored(position)) return@withTransaction false
        }

        val entity = event.toEntity()
        val inserted = records.insertEvent(entity)
        if (inserted == -1L) {
            return@withTransaction records.event(event.id) == entity
        }
        progress?.let { catalog.saveProgressIfPresent(CatalogMapper.run { it.toEntity() }) }
        true
    }

    override suspend fun finish(
        event: HistoryEvent,
        generation: Long,
        progress: PlaybackProgress?,
    ): Boolean = database.withTransaction {
        if (event.status == OperationStatus.PENDING) return@withTransaction false
        if (records.historyGenerationForSession(event.sessionId) != generation) {
            return@withTransaction false
        }
        val session = records.session(event.sessionId) ?: return@withTransaction false
        if (!event.belongsTo(session.recordBookId)) return@withTransaction false
        val recordBook = records.recordBook(session.recordBookId) ?: return@withTransaction false
        if (progress != null && progress.bookId != recordBook.catalogBookId) {
            return@withTransaction false
        }
        event.positions().forEach { position ->
            validatePosition(position)
            if (!positionIsStored(position)) return@withTransaction false
        }

        val existing = records.event(event.id) ?: return@withTransaction false
        val completed = event.toEntity()
        if (existing == completed) return@withTransaction true
        if (existing.status != OperationStatus.PENDING.name || !existing.sameOperationAs(completed)) {
            return@withTransaction false
        }
        if (records.updateEvent(completed) != 1) return@withTransaction false
        progress?.let { catalog.saveProgressIfPresent(CatalogMapper.run { it.toEntity() }) }
        true
    }

    override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) {
        records.endSession(sessionId, atMs, interrupted)
    }

    override suspend fun interruptOpenSessions(atMs: Long) = database.withTransaction {
        records.interruptPendingEvents()
        records.interruptOpenSessions(atMs)
    }

    override suspend fun clearHistory(recordBookId: String): Long = database.withTransaction {
        require(records.incrementHistoryGeneration(recordBookId) == 1) { "Unknown record book" }
        records.deleteSessions(recordBookId)
        requireNotNull(records.recordBook(recordBookId)).historyGeneration
    }

    override suspend fun detach(catalogBookIds: Set<String>) {
        if (catalogBookIds.isNotEmpty()) records.detach(catalogBookIds)
    }

    override suspend fun retainedBooks(): List<RecordBook> = database.withTransaction {
        records.retainedRecordBooks().map { entity ->
            val layout = requireNotNull(records.layout(entity.id, entity.currentLayoutRevision)) {
                "Record book has no current layout"
            }
            entity.toDomain(layout.toDomain())
        }
    }

    override suspend fun deleteRecords(recordBookId: String) {
        records.deleteRecordBook(recordBookId)
    }

    private suspend fun createRecordBook(book: Book, layout: MediaLayout): RecordBookEntity {
        val legacy = book.legacyPosition(layout)
        repeat(100) {
            val entity = RecordBookEntity(
                id = idGenerator(),
                catalogBookId = book.id,
                title = book.title,
                author = book.author,
                currentLayoutRevision = layout.revision,
                historyGeneration = 0L,
                nextSessionOrdinal = 1L,
                legacyPartId = legacy?.partId,
                legacyOffsetMs = legacy?.offsetMs,
                legacyWholeBookMs = legacy?.wholeBookMs,
                legacyLayoutRevision = legacy?.layoutRevision,
                legacyUpdatedAtMs = legacy?.let { book.progress?.updatedAtMs },
            )
            if (records.insertRecordBook(entity) != -1L) return entity
            records.recordBookByCatalogId(book.id)?.let { return it }
        }
        error("Unable to allocate a personal record ID")
    }

    private suspend fun putLayout(recordBookId: String, layout: MediaLayout) {
        val entity = layout.toEntity(recordBookId)
        val existing = records.layout(recordBookId, layout.revision)
        require(existing == null || existing == entity) { "Layout revision has different coordinates" }
        if (existing == null) require(records.insertLayout(entity) != -1L) { "Unable to save layout" }
    }

    private fun validatePosition(position: SavedPosition) {
        require(position.recordBookId.isNotBlank()) { "Position has no record book" }
        require(position.partId.isNotBlank()) { "Position has no part" }
        require(position.layoutRevision.isNotBlank()) { "Position has no layout" }
        require(position.offsetMs >= 0L) { "Position offset is negative" }
        val wholeBookMs = position.wholeBookMs
        require(wholeBookMs == null || wholeBookMs >= 0L) {
            "Whole-book position is negative"
        }
    }

    private suspend fun positionIsStored(position: SavedPosition): Boolean {
        val layout = records.layout(position.recordBookId, position.layoutRevision)?.toDomain()
            ?: return false
        return PositionResolver.resolve(position, layout) is PositionResolution.Resolved
    }
}

private fun Book.recordLayout(): MediaLayout {
    require(parts.isNotEmpty()) { "A record book needs at least one part" }
    val layoutParts = parts.map { part ->
        LayoutPart(part.id, part.durationMs.takeUnless { it == BookMath.UNKNOWN_DURATION_MS })
    }
    require(layoutParts.map(LayoutPart::id).distinct().size == layoutParts.size) {
        "Part IDs must be unique"
    }
    return MediaLayout.fromParts(layoutParts)
}

private fun Book.legacyPosition(layout: MediaLayout): SavedPosition? {
    val progress = progress ?: return null
    if (parts.isEmpty() || progress.positionMs < 0L) return null
    val partIndex = progress.partIndex ?: partIndexForPosition(progress.positionMs)
    if (partIndex !in parts.indices) return null
    val offset = progress.partPositionMs ?: offsetInPart(progress.positionMs)
    if (offset < 0L) return null
    val knownDuration = layout.parts[partIndex].durationMs
    if (knownDuration != null && offset > knownDuration) return null
    return SavedPosition(id, parts[partIndex].id, offset, progress.positionMs, layout.revision)
}

private fun MediaLayout.toEntity(recordBookId: String) = RecordLayoutEntity(
    recordBookId = recordBookId,
    revision = revision,
    partsEncoded = LayoutEncoding.encode(parts),
)

private fun RecordLayoutEntity.toDomain() = MediaLayout(revision, LayoutEncoding.decode(partsEncoded))

private fun RecordBookEntity.toDomain(layout: MediaLayout) = RecordBook(
    id = id,
    catalogBookId = catalogBookId,
    title = title,
    author = author,
    layout = layout,
    legacyRecovery = legacyRecovery(),
)

private fun RecordBookEntity.legacyRecovery(): LegacyRecoveryPoint? {
    val partId = legacyPartId ?: return null
    val offsetMs = legacyOffsetMs ?: return null
    val layoutRevision = legacyLayoutRevision ?: return null
    val updatedAtMs = legacyUpdatedAtMs ?: return null
    return LegacyRecoveryPoint(
        position = SavedPosition(id, partId, offsetMs, legacyWholeBookMs, layoutRevision),
        updatedAtMs = updatedAtMs,
    )
}

private fun Bookmark.toEntity() = BookmarkEntity(
    id,
    position.recordBookId,
    position.partId,
    position.offsetMs,
    position.wholeBookMs,
    position.layoutRevision,
    title,
    note,
    createdAtMs,
    updatedAtMs,
)

private fun BookmarkEntity.toDomain() = Bookmark(
    id,
    SavedPosition(recordBookId, partId, offsetMs, wholeBookMs, layoutRevision),
    title,
    note,
    createdAtMs,
    updatedAtMs,
)

private fun BookmarkEntity.sameCaptureAs(other: BookmarkEntity): Boolean =
    copy(title = other.title, note = other.note, updatedAtMs = other.updatedAtMs) == other

private fun HistorySession.toEntity(ordinal: Long) = HistorySessionEntity(
    id,
    recordBookId,
    startedAtMs,
    endedAtMs,
    interrupted,
    navigationOnly,
    ordinal,
)

private fun HistorySessionEntity.toDomain() = HistorySession(
    id,
    recordBookId,
    startedAtMs,
    endedAtMs,
    interrupted,
    navigationOnly,
    sessionOrdinal,
)

private fun HistorySessionEntity.sameIdentityAs(other: HistorySession): Boolean =
    id == other.id &&
        recordBookId == other.recordBookId &&
        startedAtMs == other.startedAtMs &&
        endedAtMs == other.endedAtMs &&
        interrupted == other.interrupted &&
        navigationOnly == other.navigationOnly

private fun HistoryEvent.toEntity() = HistoryEventEntity(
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

private fun HistoryEventEntity.toDomain() = HistoryEvent(
    id = id,
    sessionId = sessionId,
    sequence = sequence,
    atMs = atMs,
    kind = EventKind.valueOf(kind),
    origin = SavedPosition(
        originRecordBookId,
        originPartId,
        originOffsetMs,
        originWholeBookMs,
        originLayoutRevision,
    ),
    requested = position(
        requestedRecordBookId,
        requestedPartId,
        requestedOffsetMs,
        requestedWholeBookMs,
        requestedLayoutRevision,
    ),
    actual = position(
        actualRecordBookId,
        actualPartId,
        actualOffsetMs,
        actualWholeBookMs,
        actualLayoutRevision,
    ),
    status = OperationStatus.valueOf(status),
    reason = reason,
    relatedEventId = relatedEventId,
)

private fun position(
    recordBookId: String?,
    partId: String?,
    offsetMs: Long?,
    wholeBookMs: Long?,
    layoutRevision: String?,
): SavedPosition? {
    if (
        recordBookId == null && partId == null && offsetMs == null &&
        wholeBookMs == null && layoutRevision == null
    ) return null
    return SavedPosition(
        requireNotNull(recordBookId) { "Incomplete saved position" },
        requireNotNull(partId) { "Incomplete saved position" },
        requireNotNull(offsetMs) { "Incomplete saved position" },
        wholeBookMs,
        requireNotNull(layoutRevision) { "Incomplete saved position" },
    )
}

private fun HistoryEvent.positions(): List<SavedPosition> = listOfNotNull(origin, requested, actual)

private fun HistoryEvent.belongsTo(recordBookId: String): Boolean =
    positions().all { it.recordBookId == recordBookId }

private fun HistoryEventEntity.sameOperationAs(other: HistoryEventEntity): Boolean =
    copy(
        actualRecordBookId = other.actualRecordBookId,
        actualPartId = other.actualPartId,
        actualOffsetMs = other.actualOffsetMs,
        actualWholeBookMs = other.actualWholeBookMs,
        actualLayoutRevision = other.actualLayoutRevision,
        status = other.status,
        reason = other.reason,
    ) == other

private object LayoutEncoding {
    fun encode(parts: List<LayoutPart>): String = buildString {
        parts.forEach { part ->
            append(part.id.length)
            append(':')
            append(part.id)
            append(':')
            append(part.durationMs?.let { "d$it" } ?: "u")
            append(';')
        }
    }

    fun decode(encoded: String): List<LayoutPart> = buildList {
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
            val durationToken = encoded.substring(idEnd + 1, durationEnd)
            val duration = when {
                durationToken == "u" -> null
                durationToken.startsWith('d') -> durationToken.substring(1).toLongOrNull()
                    ?: throw IllegalArgumentException("Malformed record layout")
                else -> throw IllegalArgumentException("Malformed record layout")
            }
            add(LayoutPart(encoded.substring(idStart, idEnd), duration))
            cursor = durationEnd + 1
        }
    }
}
