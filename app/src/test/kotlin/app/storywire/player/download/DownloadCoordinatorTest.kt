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
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadCoordinatorTest {
    private val root = Files.createTempDirectory("coordinator-test").toFile()

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun managedTransferStopsAtBudgetAndCannotReplaceExistingManifest() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val coordinator = DownloadCoordinator(repository, { fakeBackend() }, { book }, managedLimit = { _, _ -> 4L })
        coordinator.enqueue(book, OfflineNetworkPolicy.UNMETERED) {}.getOrThrow()
        assertTrue(coordinator.runOnce(book.id).isFailure)
        assertEquals("STORAGE_FULL", repository.current!!.errorCategory)
        assertTrue(coordinator.enqueue(book, OfflineNetworkPolicy.UNMETERED) {}.isFailure)
        assertTrue(repository.fileStore().publishedGenerations(book.id).isEmpty())
    }

    @Test
    fun restoredAccountOffersResumeForStaleSignInButRequiresNewCredentialsAfterUnauthorizedResponse() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val backend = fakeBackend(AudioDownloadResponse(401, null, null, null, null, null))
        val coordinator = DownloadCoordinator(repository, { backend }, { book })
        val row = coordinator.startDownload(book).getOrThrow()
        repository.updateState(book.id, row.generation, OfflineDownloadState.NEEDS_SIGN_IN, "NEEDS_SIGN_IN")
        coordinator.restorePausedDownloads(SourceAccount(account.connectionId, "other"), signedIn = false)
        assertEquals(OfflineDownloadState.NEEDS_SIGN_IN, repository.current?.state)
        coordinator.restorePausedDownloads(account, signedIn = false)
        assertEquals(OfflineDownloadState.PAUSED, repository.current?.state)

        coordinator.resume(book.id)
        assertTrue(coordinator.runOnce(book.id).isFailure)
        coordinator.restorePausedDownloads(account, signedIn = false)
        assertEquals(OfflineDownloadState.NEEDS_SIGN_IN, repository.current?.state)
        coordinator.restorePausedDownloads(account, signedIn = true)
        assertEquals(OfflineDownloadState.PAUSED, repository.current?.state)
    }

    @Test
    fun startingFromPlayerAndDetailsSchedulesOnlyOneUnmeteredDownload() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val scheduled = mutableListOf<Pair<String, Boolean>>()
        val coordinator = DownloadCoordinator(
            repository, { fakeBackend() }, { book },
            onScheduled = { id, unmetered -> scheduled.add(id to unmetered) },
        )
        val first = coordinator.startDownload(book).getOrThrow()
        val second = coordinator.startDownload(book).getOrThrow()
        assertEquals(first.generation, second.generation)
        assertEquals(listOf(book.id to true), scheduled)
    }

    @Test
    fun pausingBeforeFirstCheckpointPreservesTheTailAndResumesAtTheNextByte() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val received = CompletableDeferred<Unit>()
        val requests = mutableListOf<AudioDownloadRequest>()
        val backend = object : RemoteDownloadBackend by fakeBackend() {
            override suspend fun stream(
                request: AudioDownloadRequest,
                onResponse: suspend (AudioDownloadResponse) -> Unit,
                sink: suspend (ByteArray) -> Unit,
            ): AudioDownloadResponse {
                requests.add(request)
                if (requests.size == 1) {
                    onResponse(AudioDownloadResponse(200, 5L, 5L, "etag", null, null))
                    sink("au".encodeToByteArray())
                    received.complete(Unit)
                    awaitCancellation()
                }
                val response = AudioDownloadResponse(206, 3L, 5L, "etag", null, "bytes 2-4/5")
                onResponse(response)
                sink("dio".encodeToByteArray())
                return response
            }
        }
        val coordinator = DownloadCoordinator(repository, { backend }, { book })
        val row = coordinator.startDownload(book).getOrThrow()
        val transfer = launch { coordinator.runOnce(book.id) }
        withTimeout(5_000L) { received.await() }
        transfer.cancelAndJoin()
        assertEquals(OfflineDownloadState.PAUSED, repository.current?.state)
        assertEquals(listOf(2L), repository.checkpoints)

        coordinator.resume(book.id)
        coordinator.runOnce(book.id).getOrThrow()
        assertEquals(2L, requests.last().offsetBytes)
        assertEquals("etag", requests.last().ifRange)
        assertEquals("audio", repository.fileStore().publishedFile(book.id, row.generation, 0).readText())
    }

    @Test
    fun fullResponseToRangeRequestReplacesTheEntirePartialFile() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val coordinator = DownloadCoordinator(repository, { fakeBackend() }, { book })
        val row = coordinator.startDownload(book).getOrThrow()
        val store = repository.fileStore()
        store.writeAt(store.partialFile(book.id, row.generation, 0), 0L, "stale bytes".encodeToByteArray())

        coordinator.runOnce(book.id).getOrThrow()

        assertEquals("audio", store.publishedFile(book.id, row.generation, 0).readText())
        assertEquals(listOf(11L, 0L, 5L), repository.checkpoints)
    }

    @Test
    fun smallNetworkReadsShareCheckpointsAndPublishTheFinalTail() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val chunk = ByteArray(8192) { it.toByte() }
        val size = 257L * chunk.size
        val backend = fakeBackend(
            response = AudioDownloadResponse(200, size, size, "etag", null, null),
            send = { sink -> repeat(257) { sink(chunk) } },
        )
        val coordinator = DownloadCoordinator(repository, { backend }, { book })
        val row = coordinator.startDownload(book).getOrThrow()
        coordinator.runOnce(book.id).getOrThrow()

        assertEquals(size, repository.checkpoints.last())
        assertTrue("Checkpoints: ${repository.checkpoints.size}", repository.checkpoints.size in 2..8)
        val file = repository.fileStore().publishedFile(book.id, row.generation, 0)
        assertEquals(size, file.length())
        assertTrue(file.readBytes().withIndex().all { (index, byte) -> byte == index.toByte() })
    }

    @Test
    fun coordinatorPublishesBookOnlyAfterAllPartsVerify() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val backend = fakeBackend()
        val coordinator = DownloadCoordinator(repository, { _ -> backend }, { book })

        coordinator.enqueue(book, OfflineNetworkPolicy.ANY).getOrThrow()
        coordinator.runOnce(book.id).getOrThrow()

        assertEquals(OfflineDownloadState.DOWNLOADED, repository.current!!.state)
        assertEquals(5L, repository.current!!.totalBytes)
        val generation = repository.current!!.generation
        assertEquals(listOf(generation), repository.fileStore().publishedGenerations(book.id))
        assertTrue(repository.fileStore().publishedFile(book.id, generation, 0).isFile)
    }

    @Test
    fun terminalServerResponsesAreNotRetriedAsNetworkFailures() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val backend = fakeBackend(
            response = AudioDownloadResponse(403, null, null, null, null, null),
        )
        val coordinator = DownloadCoordinator(repository, { _ -> backend }, { book })

        coordinator.enqueue(book, OfflineNetworkPolicy.ANY).getOrThrow()
        val result = coordinator.runOnce(book.id)

        assertTrue(result.isFailure)
        assertEquals(OfflineDownloadState.FAILED, repository.current!!.state)
        assertEquals("DOWNLOAD_NOT_ALLOWED", repository.current!!.errorCategory)
    }

    @Test
    fun coordinatorStopsBeforeTransferWhenStorageReserveIsUnavailable() = runBlocking {
        val repository = FakeDownloadRepository(
            OfflineDownloadFileStore(root),
            availableBytes = 256L * 1024L * 1024L - 1L,
        )
        val coordinator = DownloadCoordinator(repository, { _ -> fakeBackend() }, { book })

        coordinator.enqueue(book, OfflineNetworkPolicy.ANY).getOrThrow()
        val result = coordinator.runOnce(book.id)

        assertTrue(result.isFailure)
        assertEquals(OfflineDownloadState.FAILED, repository.current!!.state)
        assertEquals("STORAGE_FULL", repository.current!!.errorCategory)
    }

    @Test
    fun removingDownloadCancelsItsScheduledWork() = runBlocking {
        val repository = FakeDownloadRepository(OfflineDownloadFileStore(root))
        val cancelled = mutableListOf<String>()
        val coordinator = DownloadCoordinator(
            repository,
            { _ -> fakeBackend() },
            { book },
            onCancelled = cancelled::add,
        )

        coordinator.enqueue(book, OfflineNetworkPolicy.ANY).getOrThrow()
        coordinator.remove(book.id)

        assertEquals(listOf(book.id), cancelled)
    }

    private fun fakeBackend(
        response: AudioDownloadResponse = AudioDownloadResponse(200, 5L, 5L, "\"etag\"", null, null),
        send: suspend (suspend (ByteArray) -> Unit) -> Unit = { it("audio".encodeToByteArray()) },
    ) = object : RemoteDownloadBackend {
        override val account = DownloadCoordinatorTest.account

        override suspend fun refreshBook(ref: SourceBookRef): Book = book

        override suspend fun stream(
            request: AudioDownloadRequest,
            onResponse: suspend (AudioDownloadResponse) -> Unit,
            sink: suspend (ByteArray) -> Unit,
        ): AudioDownloadResponse {
            onResponse(response)
            if (response.statusCode in 200..299) send(sink)
            return response
        }
    }

    private class FakeDownloadRepository(
        private val files: OfflineDownloadFileStore,
        private val availableBytes: Long = Long.MAX_VALUE,
    ) : OfflineDownloadRepository {
        private val flow = MutableStateFlow<OfflineDownload?>(null)
        private var manifestValue: OfflineDownloadManifest? = null
        private val partValues = mutableListOf<OfflineDownloadPart>()
        val checkpoints = mutableListOf<Long>()
        val current: OfflineDownload? get() = flow.value

        override fun observeDownloads(): Flow<List<OfflineDownload>> = flow.map { listOfNotNull(it) }
        override fun observeDownload(bookId: String): Flow<OfflineDownload?> = flow
        override suspend fun find(bookId: String): OfflineDownload? = flow.value
        override suspend fun manifest(bookId: String): OfflineDownloadManifest? = manifestValue?.copy(parts = partValues.toList())

        override suspend fun createManifest(
            book: Book,
            generation: String,
            networkPolicy: OfflineNetworkPolicy,
        ): OfflineDownloadManifest {
            val parts = book.parts.mapIndexed { index, part ->
                OfflineDownloadPart(book.id, generation, part.id, index, null, null, null, "$index.audio", 0L, false, null)
            }
            manifestValue = OfflineDownloadManifest(book.id, generation, parts)
            partValues.clear()
            partValues += parts
            flow.value = OfflineDownload(
                bookId = book.id,
                accountConnectionId = account.connectionId,
                generation = generation,
                state = OfflineDownloadState.QUEUED,
                networkPolicy = networkPolicy,
                bytesDownloaded = 0L,
                totalBytes = null,
                completedParts = 0,
                totalParts = parts.size,
                errorCategory = null,
                errorMessage = null,
                createdAtMs = 1L,
                updatedAtMs = 1L,
            )
            return manifestValue!!
        }

        override suspend fun parts(bookId: String): List<OfflineDownloadPart> = partValues.toList()

        override suspend fun updateState(bookId: String, generation: String, state: OfflineDownloadState, errorCategory: String?, errorMessage: String?) {
            flow.value = flow.value!!.copy(state = state, errorCategory = errorCategory, errorMessage = errorMessage)
        }

        override suspend fun updatePartProgress(bookId: String, partId: String, generation: String, bytes: Long, etag: String?, lastModified: String?) {
            checkpoints.add(bytes)
            partValues.replacePart(partId) { it.copy(bytesDownloaded = bytes, etag = etag, lastModified = lastModified) }
        }

        override suspend fun updatePartMetadata(bookId: String, partId: String, generation: String, expectedBytes: Long, etag: String?, lastModified: String?) {
            partValues.replacePart(partId) { it.copy(expectedBytes = expectedBytes, etag = etag, lastModified = lastModified) }
            flow.value = flow.value!!.copy(totalBytes = partValues.mapNotNull { it.expectedBytes }.takeIf { it.size == partValues.size }?.sum())
        }

        override suspend fun publishPart(bookId: String, partId: String, generation: String, sha256: String) {
            val part = partValues.first { it.sourcePartId == partId }
            val published = files.publishPart(bookId, generation, part.order)
            partValues.replacePart(partId) { it.copy(complete = true, sha256 = sha256, bytesDownloaded = published.length()) }
            manifestValue = manifestValue!!.copy(parts = partValues.toList())
        }

        override suspend fun localParts(bookId: String): List<android.net.Uri>? = null
        override suspend fun remove(bookId: String) = Unit
        override suspend fun deleteForAccount(connectionId: String) = Unit
        override suspend fun preserveCompletedForAccount(connectionId: String): Set<String> = emptySet()
        override suspend fun reconcileFiles() = Unit
        override fun fileStore(): OfflineDownloadFileStore = files
        override fun offlineBytes(): Long = 0L
        override fun availableBytes(): Long = availableBytes

        private fun MutableList<OfflineDownloadPart>.replacePart(id: String, transform: (OfflineDownloadPart) -> OfflineDownloadPart) {
            val index = indexOfFirst { it.sourcePartId == id }
            this[index] = transform(this[index])
        }
    }

    private companion object {
        val account = SourceAccount("connection", "user")
        val sourceRef = SourceBookRef(account, "library", "item")
        val book = Book(
            id = "book",
            title = "Book",
            author = "Author",
            seriesName = null,
            seriesPosition = null,
            description = null,
            cover = null,
            totalDurationMs = 5_000L,
            parts = listOf(
                BookPart("part-1", "Part 1", 0, 5_000L, PlaybackResource.Source(app.storywire.model.source.SourcePartRef(sourceRef, "file-1"))),
            ),
            chapters = emptyList(),
            progress = null,
            addedAtMs = 1L,
            lastPlayedAtMs = null,
            sourceRef = sourceRef,
        )
    }
}
