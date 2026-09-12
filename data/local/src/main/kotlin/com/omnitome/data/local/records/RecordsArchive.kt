package com.omnitome.data.local.records

import androidx.room.withTransaction
import com.omnitome.data.local.db.OmnitomeDatabase
import com.omnitome.data.local.db.RecordsDao
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** A validated archive held in private, app-controlled staging until explicitly consumed. */
interface ArchiveStagingStore {
    suspend fun create(document: ArchiveDocument): String
    suspend fun read(stageId: String): ArchiveDocument?
    suspend fun discard(stageId: String)

    /** Removes a stage atomically where the backing store supports it. */
    suspend fun take(stageId: String): ArchiveDocument? {
        return read(stageId)?.also { discard(stageId) }
    }
}

/** Default process-local staging store. It never interprets a stage ID as a path or URI. */
class InMemoryArchiveStagingStore(
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) : ArchiveStagingStore {
    private val documents = ConcurrentHashMap<String, ArchiveDocument>()

    override suspend fun create(document: ArchiveDocument): String {
        repeat(100) {
            val id = idGenerator()
            require(id.isNotBlank()) { "Stage ID is blank" }
            if (documents.putIfAbsent(id, document) == null) return id
        }
        throw IllegalStateException("Unable to allocate a unique archive stage ID")
    }

    override suspend fun read(stageId: String): ArchiveDocument? = documents[stageId]

    override suspend fun discard(stageId: String) {
        documents.remove(stageId)
    }

    /** Atomically removes and returns a stage for commit. */
    override suspend fun take(stageId: String): ArchiveDocument? = documents.remove(stageId)
}

data class ArchiveReport(
    val added: Long = 0L,
    val unchanged: Long = 0L,
    val conflicting: Long = 0L,
    val unmatched: Long = 0L,
) {
    companion object {
        /** Task 8B reports validated personal books; merge classification belongs to Task 9. */
        fun forDocument(document: ArchiveDocument): ArchiveReport =
            ArchiveReport(added = document.books.size.toLong())
    }
}

data class StagedArchive(val id: String, val report: ArchiveReport)

/**
 * Exports a consistent Room snapshot and validates imports without changing live personal
 * records. Task 9 owns the eventual conflict-aware merge.
 */
class RecordsArchive(
    private val database: OmnitomeDatabase,
    private val codec: ArchiveCodec = ArchiveCodec(),
    private val staging: ArchiveStagingStore = InMemoryArchiveStagingStore(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val records: RecordsDao = database.recordsDao()

    suspend fun export(recordBookId: String?, output: OutputStream) {
        val document = withContext(ioDispatcher) {
            val snapshot = database.withTransaction {
                records.readArchiveSnapshot(recordBookId)
            }
            require(recordBookId == null || snapshot.books.any { it.id == recordBookId }) {
                "Unknown record book: $recordBookId"
            }
            ArchiveValidator.validate(snapshot)
            snapshot
        }
        // The Room read transaction is released before a potentially slow provider write.
        codec.write(document, output)
    }

    suspend fun stage(input: InputStream): StagedArchive = withContext(ioDispatcher) {
        val document = codec.read(input)
        coroutineContext.ensureActive()
        ArchiveValidator.validate(document)
        var id: String? = null
        try {
            coroutineContext.ensureActive()
            // Finish the tiny private-store write so cancellation can always remove its ID.
            id = withContext(NonCancellable) { staging.create(document) }
            coroutineContext.ensureActive()
            return@withContext StagedArchive(id, ArchiveReport.forDocument(document))
        } catch (error: kotlinx.coroutines.CancellationException) {
            id?.let { staging.discard(it) }
            throw error
        }
    }

    suspend fun commit(stageId: String): ArchiveReport = withContext(ioDispatcher) {
        require(stageId.isNotBlank()) { "Stage ID is blank" }
        val document = staging.take(stageId) ?: throw IllegalArgumentException("Unknown archive stage")
        // Deliberately no writes: Task 9 performs the validated conflict-aware merge.
        ArchiveValidator.validate(document)
        ArchiveReport.forDocument(document)
    }

    suspend fun discard(stageId: String) {
        require(stageId.isNotBlank()) { "Stage ID is blank" }
        staging.discard(stageId)
    }
}
