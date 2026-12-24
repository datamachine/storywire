package app.storywire.data.local

import android.net.Uri
import app.storywire.data.local.db.DownloadBookEntity
import app.storywire.data.local.db.DownloadDao
import app.storywire.data.local.db.DownloadPartEntity
import app.storywire.data.local.db.DownloadWithParts
import app.storywire.model.Book
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadManifest
import app.storywire.model.OfflineDownloadPart
import app.storywire.model.OfflineDownloadState
import app.storywire.model.OfflineNetworkPolicy
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourcePartRef
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface OfflineDownloadRepository {
    fun observeDownloads(): Flow<List<OfflineDownload>>
    fun observeDownload(bookId: String): Flow<OfflineDownload?>
    suspend fun find(bookId: String): OfflineDownload?
    suspend fun manifest(bookId: String): OfflineDownloadManifest?
    suspend fun createManifest(
        book: Book,
        generation: String = UUID.randomUUID().toString(),
        networkPolicy: OfflineNetworkPolicy = OfflineNetworkPolicy.UNMETERED,
    ): OfflineDownloadManifest
    suspend fun parts(bookId: String): List<OfflineDownloadPart>
    suspend fun updateState(
        bookId: String,
        generation: String,
        state: OfflineDownloadState,
        errorCategory: String? = null,
        errorMessage: String? = null,
    )
    suspend fun updatePartProgress(
        bookId: String,
        partId: String,
        generation: String,
        bytes: Long,
        etag: String?,
        lastModified: String?,
    )
    suspend fun updatePartMetadata(
        bookId: String,
        partId: String,
        generation: String,
        expectedBytes: Long,
        etag: String?,
        lastModified: String?,
    )
    suspend fun publishPart(bookId: String, partId: String, generation: String, sha256: String)
    suspend fun localParts(bookId: String): List<Uri>?
    suspend fun remove(bookId: String)
    suspend fun deleteForAccount(connectionId: String)
    suspend fun preserveCompletedForAccount(connectionId: String): Set<String>
    suspend fun reconcileFiles()
    fun fileStore(): OfflineDownloadFileStore
    fun offlineBytes(): Long
    fun availableBytes(): Long
}

/** Room-backed download state and the verified local realization of a manifest. */
class RoomOfflineDownloadRepository(
    private val dao: DownloadDao,
    private val fileStore: OfflineDownloadFileStore,
) : OfflineDownloadRepository {
    override fun observeDownloads(): Flow<List<OfflineDownload>> =
        dao.observeDownloads().map { rows -> rows.map { it.download.toDomain() } }

    override fun observeDownload(bookId: String): Flow<OfflineDownload?> =
        dao.observeDownload(bookId).map { it?.download?.toDomain() }

    override suspend fun find(bookId: String): OfflineDownload? = dao.download(bookId)?.download?.toDomain()

    override suspend fun manifest(bookId: String): OfflineDownloadManifest? =
        dao.download(bookId)?.toManifest()

    override suspend fun createManifest(
        book: Book,
        generation: String,
        networkPolicy: OfflineNetworkPolicy,
    ): OfflineDownloadManifest {
        val source = requireNotNull(book.sourceRef) { "Only source-backed books can be downloaded" }
        require(book.parts.isNotEmpty()) { "Book has no playable parts" }
        val parts = book.parts.mapIndexed { index, part ->
            val sourcePart = part.resource as? PlaybackResource.Source
                ?: error("Every downloaded part must be source-backed")
            require(sourcePart.ref.book == source) { "Download part belongs to a different source book" }
            OfflineDownloadPart(
                bookId = book.id,
                generation = generation,
                sourcePartId = part.id,
                order = index,
                expectedBytes = null,
                etag = null,
                lastModified = null,
                relativePath = "$index.audio",
                bytesDownloaded = 0L,
                complete = false,
                sha256 = null,
            )
        }
        val now = System.currentTimeMillis()
        dao.replaceManifest(
            DownloadBookEntity(
                bookId = book.id,
                accountConnectionId = source.account.connectionId,
                generation = generation,
                state = OfflineDownloadState.QUEUED.name,
                networkPolicy = networkPolicy.name,
                bytesDownloaded = 0L,
                totalBytes = null,
                completedParts = 0,
                totalParts = parts.size,
                errorCategory = null,
                errorMessage = null,
                createdAtMs = now,
                updatedAtMs = now,
            ),
            parts.map { it.toEntity() },
        )
        return OfflineDownloadManifest(book.id, generation, parts)
    }

    override suspend fun parts(bookId: String): List<OfflineDownloadPart> =
        dao.parts(bookId).map { it.toDomain() }

    override suspend fun updateState(
        bookId: String,
        generation: String,
        state: OfflineDownloadState,
        errorCategory: String?,
        errorMessage: String?,
    ) {
        dao.updateState(
            bookId = bookId,
            generation = generation,
            state = state.name,
            errorCategory = errorCategory,
            errorMessage = errorMessage?.take(MAX_ERROR_MESSAGE_LENGTH),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    override suspend fun updatePartProgress(
        bookId: String,
        partId: String,
        generation: String,
        bytes: Long,
        etag: String?,
        lastModified: String?,
    ) {
        require(bytes >= 0L) { "Downloaded bytes must not be negative" }
        dao.updatePartProgress(bookId, partId, generation, bytes, etag, lastModified)
        dao.recalculateProgress(bookId, generation, System.currentTimeMillis())
    }

    override suspend fun updatePartMetadata(
        bookId: String,
        partId: String,
        generation: String,
        expectedBytes: Long,
        etag: String?,
        lastModified: String?,
    ) {
        require(expectedBytes >= 0L) { "Expected audio bytes must not be negative" }
        dao.updatePartMetadata(bookId, partId, generation, expectedBytes, etag, lastModified)
        dao.recalculateProgress(bookId, generation, System.currentTimeMillis())
    }

    override suspend fun publishPart(bookId: String, partId: String, generation: String, sha256: String) {
        val part = dao.parts(bookId).firstOrNull { it.sourcePartId == partId }
            ?: error("Download part does not exist")
        require(part.generation == generation) { "Download generation is stale" }
        fileStore.publishPart(bookId, generation, part.partIndex)
        dao.markPartComplete(bookId, partId, generation, File(fileStore.generationDirectory(bookId, generation), part.relativePath).length(), sha256)
        dao.recalculateProgress(bookId, generation, System.currentTimeMillis())
    }

    override suspend fun localParts(bookId: String): List<Uri>? {
        val row = dao.download(bookId) ?: return null
        if (row.download.state != OfflineDownloadState.DOWNLOADED.name) return null
        val parts = row.parts.sortedBy { it.partIndex }
        if (parts.isEmpty() || parts.any { !it.complete || it.sha256.isNullOrBlank() }) return null
        val files = parts.map { part ->
            val file = File(fileStore.generationDirectory(bookId, part.generation), part.relativePath)
            file.takeIf { it.isFile && it.length() > 0L && part.sha256 == sha256(file) } ?: return null
        }
        return files.map(fileStore::fileUri)
    }

    override suspend fun remove(bookId: String) {
        withContext(Dispatchers.IO + NonCancellable) {
            // Downloads recalculates storage when Room publishes the row deletion.
            fileStore.deleteBook(bookId)
            dao.delete(bookId)
        }
    }

    override suspend fun deleteForAccount(connectionId: String) {
        val books = dao.downloadsForAccount(connectionId).map { it.bookId }
        dao.deleteForAccount(connectionId)
        books.forEach(fileStore::deleteBook)
    }

    override suspend fun preserveCompletedForAccount(connectionId: String): Set<String> {
        val rows = dao.downloadsForAccount(connectionId)
        val completed = rows
            .filter { it.state == OfflineDownloadState.DOWNLOADED.name }
            .mapTo(mutableSetOf()) { it.bookId }
        val removed = rows.map { it.bookId }.filterNot(completed::contains)
        removed.forEach { bookId ->
            dao.delete(bookId)
            fileStore.deleteBook(bookId)
        }
        return completed
    }

    override suspend fun reconcileFiles() {
        val rows = dao.allDownloads()
        rows.forEach { row ->
            val validParts = row.parts.filter { it.generation == row.download.generation }
            val validFiles = validParts.all { part ->
                val file = File(fileStore.generationDirectory(row.download.bookId, part.generation), part.relativePath)
                part.complete && file.isFile && part.sha256?.let { it == sha256(file) } == true
            }
            if (row.download.state == OfflineDownloadState.DOWNLOADING.name) {
                dao.updateState(
                    row.download.bookId,
                    row.download.generation,
                    OfflineDownloadState.QUEUED.name,
                    null,
                    null,
                    System.currentTimeMillis(),
                )
            } else if (row.download.state == OfflineDownloadState.DOWNLOADED.name && !validFiles) {
                dao.updateState(
                    row.download.bookId,
                    row.download.generation,
                    OfflineDownloadState.FAILED.name,
                    "MISSING_FILE",
                    "Offline audio is incomplete; download it again.",
                    System.currentTimeMillis(),
                )
            }
            fileStore.generationDirectories(row.download.bookId)
                .filter { it.name != row.download.generation }
                .forEach(File::deleteRecursively)
        }
        val activeDirectories = rows.map {
            fileStore.generationDirectory(it.download.bookId, it.download.generation).parentFile
        }.toSet()
        fileStore.bookDirectories()
            .filter { directory -> directory !in activeDirectories }
            .forEach(File::deleteRecursively)
    }

    override fun fileStore(): OfflineDownloadFileStore = fileStore

    override fun offlineBytes(): Long = fileStore.rootDirectory().walkTopDown()
        .filter(File::isFile)
        .filter { it.extension == "audio" || it.extension == "part" }
        .sumOf(File::length)

    override fun availableBytes(): Long = fileStore.availableBytes()

    private fun DownloadBookEntity.toDomain() = OfflineDownload(
        bookId = bookId,
        accountConnectionId = accountConnectionId,
        generation = generation,
        state = runCatching { OfflineDownloadState.valueOf(state) }.getOrDefault(OfflineDownloadState.FAILED),
        networkPolicy = runCatching { OfflineNetworkPolicy.valueOf(networkPolicy) }.getOrDefault(OfflineNetworkPolicy.UNMETERED),
        bytesDownloaded = bytesDownloaded,
        totalBytes = totalBytes,
        completedParts = completedParts,
        totalParts = totalParts,
        errorCategory = errorCategory,
        errorMessage = errorMessage,
        createdAtMs = createdAtMs,
        updatedAtMs = updatedAtMs,
    )

    private fun DownloadPartEntity.toDomain() = OfflineDownloadPart(
        bookId = bookId,
        generation = generation,
        sourcePartId = sourcePartId,
        order = partIndex,
        expectedBytes = expectedBytes,
        etag = etag,
        lastModified = lastModified,
        relativePath = relativePath,
        bytesDownloaded = bytesDownloaded,
        complete = complete,
        sha256 = sha256,
    )

    private fun DownloadWithParts.toManifest() = OfflineDownloadManifest(
        bookId = download.bookId,
        generation = download.generation,
        parts = parts.sortedBy { it.partIndex }.map { it.toDomain() },
    )

    private fun OfflineDownloadPart.toEntity() = DownloadPartEntity(
        bookId = bookId,
        generation = generation,
        sourcePartId = sourcePartId,
        partIndex = order,
        expectedBytes = expectedBytes,
        etag = etag,
        lastModified = lastModified,
        relativePath = relativePath,
        bytesDownloaded = bytesDownloaded,
        complete = complete,
        sha256 = sha256,
    )

    private companion object {
        const val MAX_ERROR_MESSAGE_LENGTH = 180
    }
}

private fun sha256(file: File): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

/** Only used for diagnostics after a download fails whole-book verification. */
suspend fun OfflineDownloadRepository.damagedPartNumbers(book: Book, generation: String): List<Int> {
    val rows = parts(book.id).associateBy { it.order }
    return book.parts.mapIndexedNotNull { index, part ->
        val row = rows[index]
        val file = fileStore().publishedFile(book.id, generation, index)
        if (row != null && row.generation == generation && row.sourcePartId == part.id && row.complete &&
            file.isFile && file.length() > 0 && row.sha256 == sha256(file)
        ) null else index + 1
    }
}
