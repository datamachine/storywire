package app.storywire.player.download

import app.storywire.data.local.OfflineDownloadRepository
import app.storywire.data.remote.AudioDownloadRequest
import app.storywire.data.remote.RemoteDownloadBackend
import app.storywire.data.remote.RemoteHttpException
import app.storywire.model.Book
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadState
import app.storywire.model.OfflineNetworkPolicy
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Serializes complete-book transfers and owns the publication boundary. */
class DownloadCoordinator(
    private val downloads: OfflineDownloadRepository,
    private val backendProvider: suspend (SourceAccount) -> RemoteDownloadBackend?,
    private val bookProvider: suspend (String) -> Book?,
    private val sourceLabelProvider: (SourceAccount) -> String = { DEFAULT_SOURCE_LABEL },
    private val onScheduled: (String, Boolean) -> Unit = { _, _ -> },
    private val networkAllowed: (OfflineNetworkPolicy) -> Boolean = { true },
    private val onCancelled: (String) -> Unit = {},
    private val onRemoved: (String) -> Unit = {},
    private val managedLimit: (String, String) -> Long? = { _, _ -> null },
) {
    private val transferLock = Mutex()
    private val manifestLock = Mutex()
    private val runningJobs = ConcurrentHashMap<String, Job>()

    suspend fun startDownload(book: Book): Result<OfflineDownload> =
        enqueue(book, OfflineNetworkPolicy.UNMETERED, onlyIfMissing = true)

    suspend fun enqueue(
        book: Book,
        networkPolicy: OfflineNetworkPolicy,
        onlyIfMissing: Boolean = false,
        manage: ((String) -> Unit)? = null,
    ): Result<OfflineDownload> = try {
        val sourceRef = book.sourceRef ?: error("Only source-backed books can be downloaded")
        val backend = backendProvider(sourceRef.account) ?: error("${sourceLabel(sourceRef.account)} is not connected")
        require(sourceRef.account == backend.account) { "Source account does not match the selected connection" }
        val fresh = backend.refreshBook(sourceRef)
        require(fresh.id == book.id) { "The remote source returned a different book identity" }
        require(fresh.sourceRef?.account == sourceRef.account) { "The remote source returned a book from another account" }
        val manifest = manifestLock.withLock {
            if (onlyIfMissing) {
                downloads.find(book.id)?.let { return Result.success(it) }
            }
            if (manage != null) {
                check(networkAllowed(networkPolicy) && downloads.find(book.id) == null)
            }
            downloads.createManifest(fresh, networkPolicy = networkPolicy).also { manage?.invoke(it.generation) }
        }
        downloads.updateState(book.id, manifest.generation, OfflineDownloadState.QUEUED)
        onScheduled(book.id, networkPolicy == OfflineNetworkPolicy.UNMETERED)
        Result.success(checkNotNull(downloads.find(book.id)))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun runOnce(bookId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val owner = currentCoroutineContext()[Job]
        if (owner != null) runningJobs[bookId] = owner
        try {
            transferLock.withLock {
            val download = downloads.find(bookId)
                ?: return@withLock Result.failure(IllegalArgumentException("Download is not queued"))
            val manifest = downloads.manifest(bookId)
                ?: return@withLock Result.failure(IllegalStateException("Download manifest is missing"))
            if (!networkAllowed(download.networkPolicy)) {
                downloads.updateState(bookId, download.generation, OfflineDownloadState.WAITING_FOR_WIFI)
                return@withLock Result.failure(IllegalStateException("The selected network is unavailable for this download"))
            }
            if (downloads.availableBytes() < MIN_FREE_STORAGE_BYTES) {
                downloads.updateState(
                    bookId,
                    download.generation,
                    OfflineDownloadState.FAILED,
                    "STORAGE_FULL",
                    "At least 256 MB of free storage is required to download audio.",
                )
                return@withLock Result.failure(IllegalStateException("Not enough free storage for an offline download"))
            }
            val book = bookProvider(bookId)
                ?: return@withLock Result.failure(IllegalArgumentException("Book is no longer in the catalog"))
            val account = book.sourceRef?.account
                ?: return@withLock Result.failure(IllegalArgumentException("Download source is missing"))
            val sourceLabel = sourceLabel(account)
            val backend = backendProvider(account)
            if (backend == null) {
                val message = "Reconnect $sourceLabel to continue."
                downloads.updateState(bookId, download.generation, OfflineDownloadState.NEEDS_SIGN_IN, "NEEDS_SIGN_IN", message)
                return@withLock Result.failure(IllegalStateException(message))
            }
            if (book.sourceRef?.account != backend.account) {
                val message = "Reconnect $sourceLabel to continue."
                downloads.updateState(bookId, download.generation, OfflineDownloadState.NEEDS_SIGN_IN, "NEEDS_SIGN_IN", message)
                return@withLock Result.failure(IllegalStateException(message))
            }

            try {
                downloads.updateState(bookId, download.generation, OfflineDownloadState.DOWNLOADING)
                var allowance = managedLimit(bookId, download.generation)?.let { it - downloads.offlineBytes() }
                for (part in manifest.parts.sortedBy { it.order }) {
                    if (part.complete && publishedFile(bookId, download.generation, part.order).isFile) continue
                    val sourcePart = book.parts.firstOrNull { it.id == part.sourcePartId }?.resource
                        as? PlaybackResource.Source
                        ?: error("Download source part is missing")
                    transferPart(
                        bookId = bookId,
                        generation = download.generation,
                        partId = part.sourcePartId,
                        partIndex = part.order,
                        offset = part.bytesDownloaded,
                        etag = part.etag,
                        lastModified = part.lastModified,
                        ref = sourcePart.ref,
                        backend = backend,
                        reserve = { size ->
                            allowance = allowance?.let { if (it < size) throw BudgetExceeded() else it - size }
                        },
                    )
                }
                downloads.updateState(bookId, download.generation, OfflineDownloadState.VERIFYING)
                val finalManifest = downloads.manifest(bookId)
                if (finalManifest?.isComplete != true) {
                    error("Offline download did not produce a complete manifest")
                }
                downloads.updateState(bookId, download.generation, OfflineDownloadState.DOWNLOADED)
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    downloads.updateState(bookId, download.generation, OfflineDownloadState.PAUSED)
                }
                throw cancelled
            } catch (error: Exception) {
                val (category, message, state) = error.downloadFailure(sourceLabel)
                downloads.updateState(bookId, download.generation, state, category, message)
                Result.failure(error)
            }
            }
        } finally {
            if (owner != null) runningJobs.remove(bookId, owner)
        }
    }

    suspend fun pause(bookId: String) {
        val download = downloads.find(bookId) ?: return
        runningJobs[bookId]?.cancel()
        downloads.updateState(bookId, download.generation, OfflineDownloadState.PAUSED)
    }

    suspend fun resume(bookId: String) {
        val download = downloads.find(bookId) ?: return
        downloads.updateState(bookId, download.generation, OfflineDownloadState.QUEUED)
        onScheduled(bookId, download.networkPolicy == OfflineNetworkPolicy.UNMETERED)
    }

    suspend fun retry(bookId: String) {
        val row = downloads.find(bookId) ?: return
        if (row.errorCategory == "MISSING_FILE") {
            val book = bookProvider(bookId) ?: return
            enqueue(book, row.networkPolicy).onFailure {
                downloads.updateState(bookId, row.generation, OfflineDownloadState.FAILED,
                    "MISSING_FILE", "Reconnect to the source to repair this download.")
            }
        } else resume(bookId)
    }

    suspend fun verify(book: Book): Boolean = withContext(Dispatchers.IO) {
        val row = downloads.find(book.id) ?: return@withContext false
        if (row.state != OfflineDownloadState.DOWNLOADED) return@withContext false
        if (CatalogOfflinePlaybackResolver(downloads).localParts(book) != null) return@withContext true
        downloads.updateState(book.id, row.generation, OfflineDownloadState.FAILED,
            "MISSING_FILE", "Audio is missing or damaged. Repair the download before travelling.")
        false
    }

    suspend fun cancel(bookId: String) = remove(bookId)

    suspend fun remove(bookId: String) = manifestLock.withLock {
        onRemoved(bookId)
        deleteDownload(bookId)
    }

    private suspend fun deleteDownload(bookId: String) {
        onCancelled(bookId)
        runningJobs[bookId]?.cancel()
        downloads.remove(bookId)
    }

    suspend fun removeManaged(bookId: String, eligible: suspend (OfflineDownload) -> Boolean) = transferLock.withLock {
        manifestLock.withLock {
            val row = downloads.find(bookId)
            if (row?.state == OfflineDownloadState.DOWNLOADED && eligible(row)) deleteDownload(bookId)
        }
    }

    suspend fun reconcile() = withContext(Dispatchers.IO) { downloads.reconcileFiles() }

    suspend fun removeForAccount(connectionId: String) = transferLock.withLock {
        val rows = downloads.observeDownloads().first().filter { it.accountConnectionId == connectionId }
        rows.forEach {
            onCancelled(it.bookId)
            runningJobs[it.bookId]?.cancel()
        }
        downloads.deleteForAccount(connectionId)
    }

    /** Keeps verified books playable after disconnecting while removing resumable remote work. */
    suspend fun preserveCompletedForAccount(connectionId: String): Set<String> = transferLock.withLock {
        val rows = downloads.observeDownloads().first().filter { it.accountConnectionId == connectionId }
        rows.filter { it.state != OfflineDownloadState.DOWNLOADED }.forEach {
            onCancelled(it.bookId)
            runningJobs[it.bookId]?.cancel()
        }
        downloads.preserveCompletedForAccount(connectionId)
    }

    suspend fun restorePausedDownloads(account: SourceAccount, signedIn: Boolean) {
        downloads.observeDownloads().first().filter {
            it.accountConnectionId == account.connectionId && it.state == OfflineDownloadState.NEEDS_SIGN_IN &&
                (signedIn || it.errorCategory != "HTTP_401")
        }.forEach { row ->
            if (bookProvider(row.bookId)?.sourceRef?.account != account) return@forEach
            val current = downloads.find(row.bookId)
            if (current == row) downloads.updateState(row.bookId, row.generation, OfflineDownloadState.PAUSED)
        }
    }

    suspend fun scheduleQueued(connectionId: String) {
        downloads.observeDownloads().first()
            .filter { it.accountConnectionId == connectionId }
            .filter { it.state == OfflineDownloadState.QUEUED || it.state == OfflineDownloadState.WAITING_FOR_WIFI }
            .forEach { download ->
                onScheduled(download.bookId, download.networkPolicy == OfflineNetworkPolicy.UNMETERED)
            }
    }

    private suspend fun transferPart(
        bookId: String,
        generation: String,
        partId: String,
        partIndex: Int,
        offset: Long,
        etag: String?,
        lastModified: String?,
        ref: app.storywire.model.source.SourcePartRef,
        backend: RemoteDownloadBackend,
        reserve: (Int) -> Unit,
    ) {
        val partial = downloads.fileStore().partialFile(bookId, generation, partIndex)
        var currentOffset = partial.length().coerceAtLeast(0L)
        if (currentOffset != offset) {
            downloads.updatePartProgress(bookId, partId, generation, currentOffset, etag, lastModified)
        }
        var currentEtag = etag
        var currentModified = lastModified
        var attempt = 0
        while (true) {
            try {
                val requestedOffset = currentOffset
                val response = downloads.fileStore().openPartial(partial).use { output ->
                    output.seek(requestedOffset)
                    var written = requestedOffset
                    var synced = requestedOffset
                    var lastSync = System.nanoTime()

                    suspend fun checkpoint() {
                        if (written == synced) return
                        output.fd.sync()
                        downloads.updatePartProgress(bookId, partId, generation, written, currentEtag, currentModified)
                        synced = written
                        lastSync = System.nanoTime()
                    }

                    try {
                        backend.stream(
                            request = AudioDownloadRequest(ref, requestedOffset, currentEtag ?: currentModified),
                            onResponse = { info ->
                                if (requestedOffset > 0L && info.statusCode == 200) {
                                    // The server ignored Range or the remote file changed.
                                    output.setLength(0L)
                                    written = 0L
                                    synced = 0L
                                    currentEtag = null
                                    currentModified = null
                                    downloads.updatePartProgress(bookId, partId, generation, 0L, null, null)
                                }
                                if (info.statusCode in 200..299) {
                                    currentEtag = info.etag ?: currentEtag
                                    currentModified = info.lastModified ?: currentModified
                                }
                            },
                            sink = { bytes ->
                                reserve(bytes.size)
                                output.write(bytes)
                                written += bytes.size
                                if (written - synced >= CHECKPOINT_BYTES || System.nanoTime() - lastSync >= CHECKPOINT_NS) {
                                    checkpoint()
                                }
                            },
                        )
                    } finally {
                        // Persist the tail before publishing, retrying or pausing.
                        if (written != synced) withContext(NonCancellable) { checkpoint() }
                    }
                }
                if (response.statusCode == 416 && attempt == 0) {
                    check(partial.delete() || !partial.exists()) { "Cannot reset partial download" }
                    currentOffset = 0L
                    currentEtag = null
                    currentModified = null
                    downloads.updatePartProgress(bookId, partId, generation, 0L, null, null)
                    attempt++
                    continue
                }
                if (response.statusCode == 401) throw AuthenticationDownloadException()
                if (response.statusCode == 403) throw DownloadPermissionException()
                if (response.statusCode !in 200..299) throw RemoteHttpException(response.statusCode, "audio download")
                val contentLength = response.contentLength
                val totalLength = response.totalLength ?: contentLength?.let {
                    if (response.statusCode == 206) requestedOffset + it else it
                }
                totalLength?.let {
                    downloads.updatePartMetadata(
                        bookId,
                        partId,
                        generation,
                        it,
                        response.etag ?: currentEtag,
                        response.lastModified ?: currentModified,
                    )
                }
                if (totalLength != null && partial.length() != totalLength) {
                    error("The remote source returned an incomplete audio file")
                }
                val digest = sha256(partial)
                downloads.publishPart(bookId, partId, generation, digest)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: AuthenticationDownloadException) {
                throw error
            } catch (error: DownloadPermissionException) {
                throw error
            } catch (error: RemoteHttpException) {
                if (error.statusCode !in 500..599) throw error
                if (attempt >= MAX_TRANSFER_RETRIES - 1) throw NetworkDownloadException(error)
                attempt++
                currentOffset = partial.length()
                delay(RETRY_DELAY_MS * (1L shl (attempt - 1)))
            } catch (error: IOException) {
                if (attempt >= MAX_TRANSFER_RETRIES - 1) throw NetworkDownloadException(error)
                attempt++
                currentOffset = partial.length()
                delay(RETRY_DELAY_MS * (1L shl (attempt - 1)))
            }
        }
    }

    private fun publishedFile(bookId: String, generation: String, index: Int): File =
        downloads.fileStore().publishedFile(bookId, generation, index)

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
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

    private fun Throwable.downloadFailure(sourceLabel: String): Triple<String, String, OfflineDownloadState> = when (this) {
        is BudgetExceeded -> Triple("STORAGE_FULL", "Automatic download budget reached. Increase it and resume.", OfflineDownloadState.FAILED)
        is AuthenticationDownloadException -> Triple("HTTP_401", "Reconnect $sourceLabel to continue.", OfflineDownloadState.NEEDS_SIGN_IN)
        is DownloadPermissionException -> Triple("DOWNLOAD_NOT_ALLOWED", "$sourceLabel does not allow this account to download audio.", OfflineDownloadState.FAILED)
        is NetworkDownloadException -> Triple("NETWORK_RETRY_EXHAUSTED", "The connection to $sourceLabel failed while downloading audio.", OfflineDownloadState.FAILED)
        is IOException -> Triple("NETWORK", "The connection to $sourceLabel failed while downloading audio.", OfflineDownloadState.FAILED)
        else -> Triple("DOWNLOAD", "$sourceLabel download failed.", OfflineDownloadState.FAILED)
    }

    private fun sourceLabel(account: SourceAccount): String = sourceLabelProvider(account).trim().ifBlank { DEFAULT_SOURCE_LABEL }

    private class BudgetExceeded : Exception()
    private class AuthenticationDownloadException : IOException("Remote source authentication is required")
    private class DownloadPermissionException : IOException("Remote source download permission was denied")
    private class NetworkDownloadException(cause: Throwable) : IOException("Remote source download connection failed", cause)

    private companion object {
        const val MIN_FREE_STORAGE_BYTES = 256L * 1024L * 1024L
        const val CHECKPOINT_BYTES = 2L * 1024 * 1024
        const val CHECKPOINT_NS = 500_000_000L
        const val MAX_TRANSFER_RETRIES = 3
        const val RETRY_DELAY_MS = 250L
        const val DEFAULT_SOURCE_LABEL = "this source"
    }
}
