package app.storywire.data.local

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import app.storywire.data.local.db.CatalogDao
import app.storywire.data.local.mapping.BookFactory
import app.storywire.data.local.mapping.ImportedFile
import app.storywire.data.local.metadata.ChapterExtractor
import app.storywire.data.local.saf.SafBookImporter
import app.storywire.model.Book
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Facade over the local catalog: persistence, SAF import, and metadata extraction. Returns
 * immutable domain [Book]s; callers never see entities or document-provider types.
 */
class LocalLibraryRepository(
    private val context: Context,
    private val dao: CatalogDao,
    private val importer: SafBookImporter,
    private val chapterExtractor: ChapterExtractor,
) {
    private val importMutex = Mutex()
    fun listeningStates() = dao.listeningStates()
    fun listeningEvents(since: Long) = dao.listeningEvents(since)

    suspend fun applyServerProgress(
        expected: app.storywire.model.PlaybackProgress?,
        progress: app.storywire.model.PlaybackProgress,
    ): Boolean = CatalogMapper.run { dao.applyServerProgress(expected?.toEntity(), progress.toEntity()) }

    suspend fun restoreProgress(progress: app.storywire.model.PlaybackProgress) {
        dao.saveProgressIfPresent(app.storywire.data.local.db.ProgressEntity(
            bookId = progress.bookId, positionMs = progress.positionMs, durationMs = progress.durationMs,
            isComplete = progress.isComplete, updatedAtMs = progress.updatedAtMs,
            partIndex = progress.partIndex, partPositionMs = progress.partPositionMs,
        ))
        dao.touchLastPlayed(progress.bookId, progress.updatedAtMs)
    }

    fun observeBooks(): Flow<List<Book>> =
        dao.observeBooksWithRelations().map { rows -> rows.map(CatalogMapper::toDomain) }

    fun observeImportedSourceBookIds(connectionId: String): Flow<Set<String>> =
        observeSourceBookIds(connectionId)

    fun observeSourceBookIds(): Flow<Set<String>> =
        dao.observeSourceBookIds().map { it.toSet() }

    fun observeSourceBookIds(connectionId: String): Flow<Set<String>> =
        dao.observeSourceBookIds(connectionId).map { it.toSet() }

    suspend fun coverUri(bookId: String): String? = dao.coverUri(bookId)

    suspend fun book(bookId: String): Book? =
        dao.bookWithRelations(bookId)?.let(CatalogMapper::toDomain)

    suspend fun importSingleFile(uri: Uri): Result<Book> = withContext(Dispatchers.IO) {
        importResult {
            importer.takePersistablePermission(uri)
            val imported = importer.importSingleFile(uri)
            if (imported.files.isEmpty()) error("No readable file")
            buildAndPersist(imported.files, imported.containerName)
        }
    }

    suspend fun importFolder(treeUri: Uri): Result<Book> = withContext(Dispatchers.IO) {
        importResult {
            importer.takePersistablePermission(treeUri)
            val imported = importer.importFolder(treeUri)
            if (imported.files.isEmpty()) error("No supported audio files in this folder")
            buildAndPersist(imported.files, imported.containerName)
        }
    }

    suspend fun touchLastPlayed(bookId: String, timestampMs: Long) {
        dao.touchLastPlayed(bookId, timestampMs)
    }

    suspend fun contextRewindLastActiveAt(bookId: String): Long? =
        dao.contextRewindLastActiveAt(bookId)

    suspend fun touchContextRewind(bookId: String, timestampMs: Long) {
        dao.touchContextRewind(bookId, timestampMs)
    }

    suspend fun cacheEmbeddedChapters(book: Book, chapters: List<app.storywire.model.Chapter>) {
        val part = book.parts.singleOrNull() ?: return
        dao.cacheEmbeddedChapters(
            CatalogMapper.run { part.toEntity(book.id) },
            chapters.mapIndexed { index, chapter -> CatalogMapper.run { chapter.toEntity(book.id, index) } },
        )
    }

    /** Replaces metadata/parts for a source-backed book while retaining local progress. */
    suspend fun saveSourceBook(book: Book) = withContext(Dispatchers.IO) {
        require(book.sourceRef != null) { "Only source-backed books can use source persistence" }
        dao.replaceAggregate(
            CatalogMapper.run { book.toEntity() },
            book.parts.map { CatalogMapper.run { it.toEntity(book.id) } },
            book.chapters.mapIndexed { index, chapter -> CatalogMapper.run { chapter.toEntity(book.id, index) } },
        )
    }

    /** Removes remote records while retaining verified books selected for offline playback. */
    suspend fun deleteBooksForSource(connectionId: String, preservedBookIds: Set<String> = emptySet()) = withContext(Dispatchers.IO) {
        val bookIds = dao.booksForSource(connectionId)
        bookIds.filterNot(preservedBookIds::contains).forEach(::deleteCover)
        if (preservedBookIds.isEmpty()) {
            dao.deleteBooksForSource(connectionId)
        } else {
            dao.deleteBooksForSourceExcept(connectionId, preservedBookIds.toList())
        }
    }

    /** Returns catalog IDs so callers can detach personal records before source deletion. */
    suspend fun bookIdsForSource(connectionId: String): List<String> = withContext(Dispatchers.IO) {
        dao.booksForSource(connectionId)
    }

    suspend fun deleteBook(bookId: String) {
        deleteCover(bookId)
        dao.deleteBook(bookId)
    }

    suspend fun clearLibrary() {
        deleteAllCovers()
        dao.deleteAllBooks()
    }

    private suspend fun buildAndPersist(files: List<ImportedFile>, containerName: String?): Book {
        val uris = files.mapNotNull { (it.resource as? app.storywire.model.PlaybackResource.Local)?.uri?.toString() }.toSet()
        require(uris.size == files.size) { "Local import contains a non-local resource" }
        for (existingId in dao.booksForResources(uris.toList())) {
            val existing = book(existingId) ?: continue
            if (existing.parts.mapNotNull { (it.resource as? app.storywire.model.PlaybackResource.Local)?.uri?.toString() }.toSet() == uris) return existing
        }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        val rawChapters = if (files.size == 1) {
            chapterExtractor.extract((files[0].resource as app.storywire.model.PlaybackResource.Local).uri)
        } else {
            emptyList()
        }

        val cover = files.firstNotNullOfOrNull { it.metadata.artworkBytes }?.let { writeCover(id, it) }

        val book = BookFactory.create(
            id = id,
            files = files,
            containerName = containerName,
            cover = cover,
            rawChapters = rawChapters,
            progress = null,
            addedAtMs = now,
            lastPlayedAtMs = null,
        )
        persist(book)
        return book
    }

    private suspend fun persist(book: Book) {
        dao.saveAggregate(CatalogMapper.run { book.toEntity() },
            book.parts.map { CatalogMapper.run { it.toEntity(book.id) } },
            book.chapters.mapIndexed { index, chapter ->
            CatalogMapper.run { chapter.toEntity(book.id, index) }
        })
    }

    private suspend fun <T> importResult(block: suspend () -> T): Result<T> = try {
        Result.success(importMutex.withLock { block() })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun writeCover(bookId: String, bytes: ByteArray): Uri? = runCatching {
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val file = File(dir, "$bookId.img")
        file.writeBytes(bytes)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()

    private fun deleteCover(bookId: String) {
        runCatching { File(context.filesDir, "covers/$bookId.img").delete() }
    }

    private fun deleteAllCovers() {
        runCatching { File(context.filesDir, "covers").deleteRecursively() }
    }
}
