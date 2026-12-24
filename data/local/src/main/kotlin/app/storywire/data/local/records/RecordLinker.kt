package app.storywire.data.local.records

import androidx.room.withTransaction
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.data.local.db.RecordLinkEntity
import app.storywire.data.local.db.RecordLayoutEntity
import app.storywire.model.BookMath
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.RecordLinkValidation
import app.storywire.model.records.SavedPosition
import kotlinx.coroutines.CancellationException

/** The persisted, explicit approval used to resolve imported coordinates safely. */
data class RecordLink(
    val recordBookId: String,
    val catalogBookId: String,
    val sourceRevision: String,
    val targetRevision: String,
    val sourceToTargetPartIds: Map<String, String>,
)

/** Validates and persists explicit personal-record to catalog relinking choices. */
class RecordLinker(private val database: StorywireDatabase) {
    private val records = database.recordsDao()
    private val catalog = database.catalogDao()

    /**
     * Validates every input and then writes the approved link and catalog association atomically.
     * Invalid user input is returned as a failed result; coroutine cancellation is propagated.
     */
    suspend fun link(
        recordBookId: String,
        catalogBookId: String,
        partMapping: Map<String, String>,
    ): Result<Unit> {
        return try {
            database.withTransaction {
                require(recordBookId.isNotBlank()) { "Record book ID is blank" }
                require(catalogBookId.isNotBlank()) { "Catalog book ID is blank" }

                val source = records.recordBook(recordBookId)
                    ?: throw IllegalArgumentException("Unknown record book: $recordBookId")
                val target = catalog.bookWithRelations(catalogBookId)
                    ?: throw IllegalArgumentException("Unknown catalog book: $catalogBookId")
                val sourceLayoutEntity = records.layout(recordBookId, source.currentLayoutRevision)
                    ?: throw IllegalArgumentException("Source record layout is unavailable")
                val sourceLayout = sourceLayoutEntity.toDomainLayout()
                val targetLayout = target.toCatalogLayout()
                val validated = RecordLinkValidation.validate(sourceLayout, targetLayout, partMapping)
                    .getOrElse { throw it }
                validateEndpoints(recordBookId, sourceLayout, targetLayout, validated.sourceToTargetPartIds)
                val catalogOwner = records.recordBookByCatalogId(catalogBookId)
                require(catalogOwner == null || catalogOwner.id == recordBookId) {
                    "Catalog book is already associated with another record book"
                }

                val existing = records.recordLinkForRecord(recordBookId)
                if (existing != null) {
                    if (existing.catalogBookId == catalogBookId) {
                        require(source.catalogBookId == null || source.catalogBookId == catalogBookId) {
                            "Record book is associated with another catalog book"
                        }
                        if (source.catalogBookId == null) {
                            require(records.associateCatalogBook(recordBookId, catalogBookId) == 1) {
                                "Unable to restore catalog association"
                            }
                        }
                        require(existing.sourceRevision == validated.sourceRevision) {
                            "Approved link source revision changed"
                        }
                        require(existing.targetRevision == validated.targetRevision) {
                            "Approved link target revision changed"
                        }
                        require(decodeMapping(existing.partMappingEncoded) == validated.sourceToTargetPartIds) {
                            "Record book already has a different approved mapping"
                        }
                    } else {
                        val oldCatalogStillExists = catalog.bookWithRelations(existing.catalogBookId) != null
                        require(!oldCatalogStillExists) {
                            "Record book already has a different approved link"
                        }
                        require(records.recordLinkForCatalog(catalogBookId) == null) {
                            "Catalog book already has an approved record link"
                        }
                        records.deleteRecordLink(recordBookId)
                        require(records.replaceCatalogBookAssociation(recordBookId, catalogBookId) == 1) {
                            "Unable to replace stale catalog association"
                        }
                        records.insertRecordLink(
                            RecordLinkEntity(
                                recordBookId = recordBookId,
                                catalogBookId = catalogBookId,
                                sourceRevision = validated.sourceRevision,
                                targetRevision = validated.targetRevision,
                                partMappingEncoded = encodeMapping(validated.sourceToTargetPartIds),
                            ),
                        )
                    }
                } else {
                    require(records.recordLinkForCatalog(catalogBookId) == null) {
                        "Catalog book already has an approved record link"
                    }
                    val currentCatalogIsStale = source.catalogBookId?.let { catalog.bookWithRelations(it) == null } ?: false
                    require(source.catalogBookId == null || source.catalogBookId == catalogBookId || currentCatalogIsStale) {
                        "Record book is already associated with another catalog book"
                    }
                    if (source.catalogBookId == null) {
                        require(records.associateCatalogBook(recordBookId, catalogBookId) == 1) {
                            "Unable to associate record book with catalog book"
                        }
                    } else if (source.catalogBookId != catalogBookId) {
                        require(records.replaceCatalogBookAssociation(recordBookId, catalogBookId) == 1) {
                            "Unable to replace stale catalog association"
                        }
                    }
                    records.insertRecordLink(
                        RecordLinkEntity(
                            recordBookId = recordBookId,
                            catalogBookId = catalogBookId,
                            sourceRevision = validated.sourceRevision,
                            targetRevision = validated.targetRevision,
                            partMappingEncoded = encodeMapping(validated.sourceToTargetPartIds),
                        ),
                    )
                }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IllegalArgumentException) {
            Result.failure(failure)
        }
    }

    suspend fun linkForRecord(recordBookId: String): RecordLink? =
        records.recordLinkForRecord(recordBookId)?.toDomain()

    suspend fun linkForCatalog(catalogBookId: String): RecordLink? =
        records.recordLinkForCatalog(catalogBookId)?.toDomain()

    private fun validateEndpoints(
        recordBookId: String,
        source: MediaLayout,
        target: MediaLayout,
        mapping: Map<String, String>,
    ) {
        source.parts.forEach { sourcePart ->
            val offsets = listOfNotNull(0L, sourcePart.durationMs).distinct()
            offsets.forEach { offset ->
                val resolution = PositionResolver.resolve(
                    SavedPosition(recordBookId, sourcePart.id, offset, null, source.revision),
                    target,
                    approvedMapping = mapping,
                    approvedRevision = target.revision,
                )
                require(resolution is PositionResolution.Resolved) {
                    "Part mapping cannot resolve source part ${sourcePart.id} at $offset ms"
                }
            }
        }
    }
}

private fun RecordLinkEntity.toDomain(): RecordLink = RecordLink(
    recordBookId = recordBookId,
    catalogBookId = catalogBookId,
    sourceRevision = sourceRevision,
    targetRevision = targetRevision,
    sourceToTargetPartIds = decodeMapping(partMappingEncoded),
)

private fun RecordLayoutEntity.toDomainLayout(): MediaLayout =
    MediaLayout(revision, decodeParts(partsEncoded))

private fun app.storywire.data.local.db.BookWithRelations.toCatalogLayout(): MediaLayout =
    MediaLayout.fromParts(
        parts.sortedBy { it.partIndex }.map { part ->
            LayoutPart(part.id, part.durationMs.takeUnless { it == BookMath.UNKNOWN_DURATION_MS })
        },
    )

private fun encodeMapping(mapping: Map<String, String>): String = buildString {
    mapping.toSortedMap().forEach { (source, target) ->
        append(source.length)
        append(':')
        append(source)
        append(':')
        append(target.length)
        append(':')
        append(target)
        append(';')
    }
}

private fun decodeMapping(encoded: String): Map<String, String> = buildMap {
    var cursor = 0
    while (cursor < encoded.length) {
        val sourceLengthEnd = encoded.indexOf(':', cursor)
        require(sourceLengthEnd > cursor) { "Malformed approved record mapping" }
        val sourceLength = encoded.substring(cursor, sourceLengthEnd).toIntOrNull()
            ?: throw IllegalArgumentException("Malformed approved record mapping")
        require(sourceLength >= 0) { "Malformed approved record mapping" }
        val sourceStart = sourceLengthEnd + 1
        val sourceEnd = sourceStart + sourceLength
        require(sourceEnd < encoded.length && encoded[sourceEnd] == ':') {
            "Malformed approved record mapping"
        }
        val targetLengthStart = sourceEnd + 1
        val targetLengthEnd = encoded.indexOf(':', targetLengthStart)
        require(targetLengthEnd > targetLengthStart) { "Malformed approved record mapping" }
        val targetLength = encoded.substring(targetLengthStart, targetLengthEnd).toIntOrNull()
            ?: throw IllegalArgumentException("Malformed approved record mapping")
        require(targetLength >= 0) { "Malformed approved record mapping" }
        val targetStart = targetLengthEnd + 1
        val targetEnd = targetStart + targetLength
        require(targetEnd < encoded.length && encoded[targetEnd] == ';') {
            "Malformed approved record mapping"
        }
        val source = encoded.substring(sourceStart, sourceEnd)
        val target = encoded.substring(targetStart, targetEnd)
        require(source.isNotBlank() && target.isNotBlank()) { "Malformed approved record mapping" }
        require(put(source, target) == null) { "Malformed approved record mapping" }
        cursor = targetEnd + 1
    }
    require(isNotEmpty()) { "Malformed approved record mapping" }
}

private fun decodeParts(encoded: String): List<LayoutPart> = buildList {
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
        add(LayoutPart(encoded.substring(idStart, idEnd), duration))
        cursor = durationEnd + 1
    }
    require(isNotEmpty()) { "Source record layout is empty" }
}
