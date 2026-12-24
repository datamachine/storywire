package app.storywire.data.local.records

import androidx.room.withTransaction
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.data.local.db.RecordsDao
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
    private val maxStages: Int = MAX_STAGES,
    private val maxBytes: Long = ArchiveValidator.MAX_BYTES,
) : ArchiveStagingStore {
    init {
        require(maxStages > 0) { "Stage limit must be positive" }
        require(maxBytes >= 0L) { "Stage byte limit must not be negative" }
    }

    private val documents = ConcurrentHashMap<String, ArchiveDocument>()
    private val sizes = ConcurrentHashMap<String, Long>()
    private val lock = Any()
    private var stagedBytes = 0L

    override suspend fun create(document: ArchiveDocument): String {
        val size = document.estimatedArchiveBytes()
        require(size <= maxBytes) { "Private archive staging byte limit exceeded" }
        synchronized(lock) {
            check(documents.size < maxStages) { "Private archive staging count limit exceeded" }
            require(size <= maxBytes - stagedBytes) { "Private archive staging byte limit exceeded" }
            repeat(100) {
                val id = idGenerator()
                require(id.isNotBlank()) { "Stage ID is blank" }
                if (documents.putIfAbsent(id, document) == null) {
                    sizes[id] = size
                    stagedBytes += size
                    return id
                }
            }
        }
        throw IllegalStateException("Unable to allocate a unique archive stage ID")
    }

    override suspend fun read(stageId: String): ArchiveDocument? = documents[stageId]

    override suspend fun discard(stageId: String) {
        synchronized(lock) {
            documents.remove(stageId)
            stagedBytes -= sizes.remove(stageId) ?: 0L
        }
    }

    /** Atomically removes and returns a stage for commit. */
    override suspend fun take(stageId: String): ArchiveDocument? = synchronized(lock) {
        val document = documents.remove(stageId)
        stagedBytes -= sizes.remove(stageId) ?: 0L
        document
    }

    companion object {
        const val MAX_STAGES = 4
    }
}

/**
 * Deliberately conservative, allocation-free retained-size budget. It includes fixed object,
 * list, JSON punctuation, and field overhead plus worst-case escaped UTF-8 width, so short-string
 * documents cannot evade the aggregate staging cap through per-record overhead.
 */
private fun ArchiveDocument.estimatedArchiveBytes(): Long {
    var total = 4096L
    fun string(value: String?) {
        if (value != null) {
            // Six bytes covers JSON escapes; eight also covers UTF-8 expansion/surrogate pairs.
            total = total.saturatingAdd(16L + value.length.toLong().saturatingMultiply(8L))
        }
    }
    fun position(value: ArchivePosition?) {
        if (value == null) return
        string(value.recordBookId); string(value.partId); string(value.layoutRevision)
        total = total.saturatingAdd(256L)
    }
    books.forEach { book ->
        total = total.saturatingAdd(512L)
        string(book.id); string(book.catalogBookId); string(book.title); string(book.author); string(book.currentLayoutRevision)
        book.legacyRecovery?.let { position(it.position); total = total.saturatingAdd(128L) }
    }
    layouts.forEach { layout ->
        total = total.saturatingAdd(512L)
        string(layout.recordBookId); string(layout.revision)
        layout.parts.forEach { part -> string(part.id); total = total.saturatingAdd(256L) }
    }
    bookmarks.forEach { bookmark ->
        total = total.saturatingAdd(768L)
        string(bookmark.id); position(bookmark.position); string(bookmark.title); string(bookmark.note)
    }
    sessions.forEach { session ->
        total = total.saturatingAdd(512L)
        string(session.id); string(session.recordBookId)
    }
    events.forEach { event ->
        total = total.saturatingAdd(1_024L)
        string(event.id); string(event.sessionId); position(event.origin); position(event.requested); position(event.actual)
        string(event.reason); string(event.relatedEventId)
    }
    return total
}

private fun Long.saturatingAdd(value: Long): Long = if (Long.MAX_VALUE - this < value) Long.MAX_VALUE else this + value
private fun Long.saturatingMultiply(value: Long): Long = if (this > Long.MAX_VALUE / value) Long.MAX_VALUE else this * value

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
    private val database: StorywireDatabase,
    private val codec: ArchiveCodec = ArchiveCodec(),
    private val staging: ArchiveStagingStore = InMemoryArchiveStagingStore(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val records: RecordsDao = database.recordsDao()
    private val bookmarkChoices = ConcurrentHashMap<String, Map<String, BookmarkConflictChoice>>()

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
            id?.let { stageId -> withContext(NonCancellable) { staging.discard(stageId) } }
            throw error
        }
    }

    suspend fun commit(stageId: String): ArchiveReport = withContext(ioDispatcher) {
        require(stageId.isNotBlank()) { "Stage ID is blank" }
        val document = staging.read(stageId) ?: throw IllegalArgumentException("Unknown archive stage")
        ArchiveValidator.validate(document)
        val report = ArchiveMerger(database).merge(document, bookmarkChoices[stageId].orEmpty())
        // Keep a conflicted stage available for an explicit bookmark decision or retry after the
        // caller resolves a renewed concurrent-edit conflict.
        if (report.conflicting == 0L) {
            staging.discard(stageId)
            bookmarkChoices.remove(stageId)
        }
        report
    }

    /**
     * Returns the validated document currently held by private staging.
     *
     * The app uses this only to render an explicit import summary and editable bookmark
     * conflicts before commit. The document is still owned by this staging instance and can
     * only be consumed through [commit] or removed through [discard].
     */
    suspend fun stagedDocument(stageId: String): ArchiveDocument? {
        require(stageId.isNotBlank()) { "Stage ID is blank" }
        return staging.read(stageId)
    }

    /** Records an explicit editable-bookmark choice against the value seen when chosen. */
    suspend fun resolveBookmarkConflict(stageId: String, bookmarkId: String, useImported: Boolean) {
        require(stageId.isNotBlank()) { "Stage ID is blank" }
        val document = staging.read(stageId) ?: throw IllegalArgumentException("Unknown archive stage")
        require(document.bookmarks.any { it.id == bookmarkId }) { "Unknown staged bookmark" }
        val existing = records.bookmark(bookmarkId)
        requireNotNull(existing) { "Bookmark has no local conflict" }
        bookmarkChoices.compute(stageId) { _, prior ->
            (prior.orEmpty() + (bookmarkId to BookmarkConflictChoice(useImported, existing)))
        }
    }

    suspend fun discard(stageId: String) {
        require(stageId.isNotBlank()) { "Stage ID is blank" }
        staging.discard(stageId)
        bookmarkChoices.remove(stageId)
    }
}
