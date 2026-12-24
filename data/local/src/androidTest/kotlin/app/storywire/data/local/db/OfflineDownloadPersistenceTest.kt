package app.storywire.data.local.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.model.OfflineDownloadState
import app.storywire.data.local.OfflineDownloadFileStore
import app.storywire.data.local.RoomOfflineDownloadRepository
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineDownloadPersistenceTest {
    private lateinit var database: StorywireDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), StorywireDatabase::class.java,
        ).setQueryExecutor(Executors.newSingleThreadExecutor()).build()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun downloadPartProgressSurvivesDaoRoundTrip() = runBlocking {
        database.catalogDao().upsertBook(
            BookEntity(
                id = "book",
                title = "Book",
                author = null,
                seriesName = null,
                seriesPosition = null,
                description = null,
                coverUri = null,
                totalDurationMs = 1_000L,
                addedAtMs = 1L,
                lastPlayedAtMs = null,
            ),
        )
        val book = DownloadBookEntity(
            bookId = "book",
            accountConnectionId = "connection",
            generation = "generation-a",
            state = OfflineDownloadState.QUEUED.name,
            networkPolicy = "UNMETERED",
            bytesDownloaded = 0L,
            totalBytes = 512L,
            completedParts = 0,
            totalParts = 1,
            errorCategory = null,
            errorMessage = null,
            createdAtMs = 1L,
            updatedAtMs = 1L,
        )
        val part = DownloadPartEntity(
            bookId = "book",
            generation = "generation-a",
            sourcePartId = "part-1",
            partIndex = 0,
            expectedBytes = 512L,
            etag = "\"etag-a\"",
            lastModified = null,
            relativePath = "0.audio",
            bytesDownloaded = 0L,
            complete = false,
            sha256 = null,
        )

        database.downloadDao().upsertBook(book)
        database.downloadDao().upsertParts(listOf(part))
        database.downloadDao().updatePartProgress(
            bookId = "book",
            partId = "part-1",
            generation = "generation-a",
            bytes = 512L,
            etag = "\"etag-a\"",
            lastModified = null,
        )

        assertEquals(512L, database.downloadDao().parts("book").single().bytesDownloaded)
    }

    @Test
    fun removingPausedDownloadFreesPartialFilesAndKeepsListeningProgress() = runBlocking {
        val catalog = database.catalogDao()
        val progress = ProgressEntity("paused", 400L, 1_000L, isComplete = false, updatedAtMs = 1L)
        catalog.upsertBook(book("paused"))
        catalog.upsertProgress(progress)
        val row = download("paused", OfflineDownloadState.PAUSED.name)
        database.downloadDao().upsertBook(row)
        val root = File(
            ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir,
            "offline-persistence-${System.nanoTime()}",
        )
        try {
            val files = OfflineDownloadFileStore(root)
            val repository = RoomOfflineDownloadRepository(database.downloadDao(), files)
            files.writeAt(files.partialFile(row.bookId, row.generation, 0), 0L, ByteArray(8192))
            assertEquals(8192L, repository.offlineBytes())

            repository.remove(row.bookId)

            assertEquals(0L, repository.offlineBytes())
            assertEquals(null, repository.find(row.bookId))
            assertEquals(progress, catalog.bookWithRelations(row.bookId)?.progress?.single())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun disconnectCleanupKeepsCompletedDownloadsAndRemovesIncompleteOnes() = runBlocking {
        database.catalogDao().upsertBook(book("complete"))
        database.catalogDao().upsertBook(book("queued"))
        database.downloadDao().upsertBook(download("complete", OfflineDownloadState.DOWNLOADED.name))
        database.downloadDao().upsertBook(download("queued", OfflineDownloadState.QUEUED.name))
        val root = File(
            ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir,
            "offline-persistence-${System.nanoTime()}",
        )
        try {
            val repository = RoomOfflineDownloadRepository(
                database.downloadDao(),
                OfflineDownloadFileStore(root),
            )

            assertEquals(setOf("complete"), repository.preserveCompletedForAccount("connection"))
            assertEquals("complete", database.downloadDao().download("complete")?.download?.bookId)
            assertEquals(null, database.downloadDao().download("queued"))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun book(id: String) = BookEntity(
        id = id,
        title = id,
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        coverUri = null,
        totalDurationMs = 1_000L,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
        sourceConnectionId = "connection",
        sourceUserId = "user",
        sourceLibraryId = "library",
        sourceItemId = id,
    )

    private fun download(bookId: String, state: String) = DownloadBookEntity(
        bookId = bookId,
        accountConnectionId = "connection",
        generation = "generation-$bookId",
        state = state,
        networkPolicy = "UNMETERED",
        bytesDownloaded = 0L,
        totalBytes = null,
        completedParts = 0,
        totalParts = 0,
        errorCategory = null,
        errorMessage = null,
        createdAtMs = 1L,
        updatedAtMs = 1L,
    )
}
