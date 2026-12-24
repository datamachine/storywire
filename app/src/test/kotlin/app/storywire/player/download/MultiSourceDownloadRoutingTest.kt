package app.storywire.player.download

import app.storywire.data.local.OfflineDownloadFileStore
import app.storywire.data.local.OfflineDownloadRepository
import app.storywire.data.remote.AudioDownloadRequest
import app.storywire.data.remote.AudioDownloadResponse
import app.storywire.data.remote.RemoteDownloadBackend
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadManifest
import app.storywire.model.OfflineDownloadPart
import app.storywire.model.OfflineDownloadState
import app.storywire.model.OfflineNetworkPolicy
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiSourceDownloadRoutingTest {
    private val root = Files.createTempDirectory("multi-source-download-test").toFile()

    @After fun tearDown() { root.deleteRecursively() }

    @Test
    fun restoredQueuedTransfersUseOnlyTheirDurableSourceAccountBackend() = runBlocking {
        val repository = MultiDownloadRepository(OfflineDownloadFileStore(root))
        val first = book("first", SourceAccount("server-a", "user-a"))
        val second = book("second", SourceAccount("server-b", "user-b"))
        val queueBackends = listOf(CountingBackend(first), CountingBackend(second)).associateBy { it.account }
        val queued = DownloadCoordinator(
            downloads = repository,
            backendProvider = { account -> queueBackends[account] },
            bookProvider = mapOf(first.id to first, second.id to second)::get,
        )
        queued.enqueue(first, OfflineNetworkPolicy.ANY).getOrThrow()
        queued.enqueue(second, OfflineNetworkPolicy.ANY).getOrThrow()

        val firstAfterRestart = CountingBackend(first)
        val secondAfterRestart = CountingBackend(second)
        val restored = DownloadCoordinator(
            downloads = repository,
            backendProvider = { account ->
                mapOf(
                    requireNotNull(first.sourceRef).account to firstAfterRestart,
                    requireNotNull(second.sourceRef).account to secondAfterRestart,
                )[account]
            },
            bookProvider = mapOf(first.id to first, second.id to second)::get,
        )

        restored.runOnce(first.id).getOrThrow()
        restored.runOnce(second.id).getOrThrow()

        assertEquals(1, firstAfterRestart.streamRequests)
        assertEquals(1, secondAfterRestart.streamRequests)
        assertEquals(OfflineDownloadState.DOWNLOADED, repository.download(first.id)?.state)
        assertEquals(OfflineDownloadState.DOWNLOADED, repository.download(second.id)?.state)
    }

    @Test
    fun expiredAccountMarksOnlyItsOwnQueuedTransferNeedsSignIn() = runBlocking {
        val repository = MultiDownloadRepository(OfflineDownloadFileStore(root))
        val expired = book("expired", SourceAccount("server-expired", "user-expired"))
        val active = book("active", SourceAccount("server-active", "user-active"))
        val queueBackends = listOf(CountingBackend(expired), CountingBackend(active)).associateBy { it.account }
        val queued = DownloadCoordinator(
            downloads = repository,
            backendProvider = { account -> queueBackends[account] },
            bookProvider = mapOf(expired.id to expired, active.id to active)::get,
        )
        queued.enqueue(expired, OfflineNetworkPolicy.ANY).getOrThrow()
        queued.enqueue(active, OfflineNetworkPolicy.ANY).getOrThrow()

        val activeAfterRestart = CountingBackend(active)
        val restored = DownloadCoordinator(
            downloads = repository,
            backendProvider = { account -> activeAfterRestart.takeIf { it.account == account } },
            bookProvider = mapOf(expired.id to expired, active.id to active)::get,
            sourceLabelProvider = { account ->
                if (account == requireNotNull(expired.sourceRef).account) "Plex at Home" else "Audiobookshelf"
            },
        )

        assertTrue(restored.runOnce(expired.id).isFailure)
        restored.runOnce(active.id).getOrThrow()

        assertEquals(OfflineDownloadState.NEEDS_SIGN_IN, repository.download(expired.id)?.state)
        assertEquals("Reconnect Plex at Home to continue.", repository.download(expired.id)?.errorMessage)
        assertEquals(OfflineDownloadState.DOWNLOADED, repository.download(active.id)?.state)
        assertEquals(1, activeAfterRestart.streamRequests)
    }

    private fun book(id: String, account: SourceAccount): Book {
        val ref = SourceBookRef(account, "library", "item-$id")
        return Book(
            id = id,
            title = id,
            author = "Author",
            seriesName = null,
            seriesPosition = null,
            description = null,
            cover = null,
            totalDurationMs = 5_000L,
            parts = listOf(BookPart("part-$id", "Part", 0, 5_000L, PlaybackResource.Source(SourcePartRef(ref, "file-$id")))),
            chapters = emptyList(), progress = null, addedAtMs = 1L, lastPlayedAtMs = null, sourceRef = ref,
        )
    }

    private class CountingBackend(private val book: Book) : RemoteDownloadBackend {
        override val account: SourceAccount = requireNotNull(book.sourceRef).account
        var streamRequests = 0

        override suspend fun refreshBook(ref: SourceBookRef): Book {
            require(ref == book.sourceRef)
            return book
        }

        override suspend fun stream(
            request: AudioDownloadRequest,
            onResponse: suspend (AudioDownloadResponse) -> Unit,
            sink: suspend (ByteArray) -> Unit,
        ): AudioDownloadResponse {
            require(request.ref.book.account == account)
            streamRequests++
            val response = AudioDownloadResponse(200, 5L, 5L, "etag", null, null)
            onResponse(response)
            sink("audio".encodeToByteArray())
            return response
        }
    }

    private class MultiDownloadRepository(private val files: OfflineDownloadFileStore) : OfflineDownloadRepository {
        private val downloads = MutableStateFlow<Map<String, OfflineDownload>>(emptyMap())
        private val manifests = mutableMapOf<String, OfflineDownloadManifest>()
        private val parts = mutableMapOf<String, MutableList<OfflineDownloadPart>>()

        fun download(bookId: String): OfflineDownload? = downloads.value[bookId]
        override fun observeDownloads(): Flow<List<OfflineDownload>> = downloads.map { it.values.toList() }
        override fun observeDownload(bookId: String): Flow<OfflineDownload?> = downloads.map { it[bookId] }
        override suspend fun find(bookId: String): OfflineDownload? = download(bookId)
        override suspend fun manifest(bookId: String): OfflineDownloadManifest? = manifests[bookId]

        override suspend fun createManifest(book: Book, generation: String, networkPolicy: OfflineNetworkPolicy): OfflineDownloadManifest {
            val source = requireNotNull(book.sourceRef)
            val manifestParts = book.parts.mapIndexed { index, part ->
                OfflineDownloadPart(book.id, generation, part.id, index, null, null, null, "$index.audio", 0L, false, null)
            }
            manifests[book.id] = OfflineDownloadManifest(book.id, generation, manifestParts)
            parts[book.id] = manifestParts.toMutableList()
            update(book.id, OfflineDownload(book.id, source.account.connectionId, generation, OfflineDownloadState.QUEUED, networkPolicy, 0L, null, 0, manifestParts.size, null, null, 1L, 1L))
            return requireNotNull(manifests[book.id])
        }

        override suspend fun parts(bookId: String) = parts[bookId].orEmpty().toList()
        override suspend fun updateState(bookId: String, generation: String, state: OfflineDownloadState, errorCategory: String?, errorMessage: String?) {
            update(bookId, requireNotNull(download(bookId)).copy(state = state, errorCategory = errorCategory, errorMessage = errorMessage))
        }
        override suspend fun updatePartProgress(bookId: String, partId: String, generation: String, bytes: Long, etag: String?, lastModified: String?) = replacePart(bookId, partId) { it.copy(bytesDownloaded = bytes, etag = etag, lastModified = lastModified) }
        override suspend fun updatePartMetadata(bookId: String, partId: String, generation: String, expectedBytes: Long, etag: String?, lastModified: String?) {
            replacePart(bookId, partId) { it.copy(expectedBytes = expectedBytes, etag = etag, lastModified = lastModified) }
            update(bookId, requireNotNull(download(bookId)).copy(totalBytes = parts.getValue(bookId).sumOf { it.expectedBytes ?: 0L }))
        }
        override suspend fun publishPart(bookId: String, partId: String, generation: String, sha256: String) {
            val part = parts.getValue(bookId).first { it.sourcePartId == partId }
            files.publishPart(bookId, generation, part.order)
            replacePart(bookId, partId) { it.copy(complete = true, sha256 = sha256, bytesDownloaded = 5L) }
            manifests[bookId] = OfflineDownloadManifest(bookId, generation, parts.getValue(bookId).toList())
        }
        override suspend fun localParts(bookId: String): List<android.net.Uri>? = null
        override suspend fun remove(bookId: String) { downloads.value = downloads.value - bookId }
        override suspend fun deleteForAccount(connectionId: String) = Unit
        override suspend fun preserveCompletedForAccount(connectionId: String): Set<String> = emptySet()
        override suspend fun reconcileFiles() = Unit
        override fun fileStore() = files
        override fun offlineBytes() = 0L
        override fun availableBytes() = Long.MAX_VALUE

        private fun update(bookId: String, download: OfflineDownload) { downloads.value = downloads.value + (bookId to download) }
        private fun replacePart(bookId: String, partId: String, transform: (OfflineDownloadPart) -> OfflineDownloadPart) {
            val values = parts.getValue(bookId)
            val index = values.indexOfFirst { it.sourcePartId == partId }
            values[index] = transform(values[index])
        }
    }
}
