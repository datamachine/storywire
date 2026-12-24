package app.storywire.data.local.records

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.data.local.db.BookmarkEntity
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.data.local.db.RecordBookEntity
import app.storywire.data.local.db.RecordLayoutEntity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordsArchiveRoomTest {
    private lateinit var database: StorywireDatabase
    private lateinit var archive: RecordsArchive

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), StorywireDatabase::class.java,
        ).build()
        archive = RecordsArchive(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun exportSupportsOneBookAndAllBooksWithoutPortableResourceFields() = runBlocking {
        insertBook("book-1", "First")
        insertBook("book-2", "Second")
        database.recordsDao().insertLayout(layout("book-1"))
        database.recordsDao().insertLayout(layout("book-2"))
        database.recordsDao().putBookmark(
            BookmarkEntity("bookmark-1", "book-1", "part-1", 10L, 10L, "layout-1", "Title", "note", 1L, 2L),
        )

        val allOutput = ByteArrayOutputStream()
        archive.export(null, allOutput)
        val all = ArchiveCodec().read(ByteArrayInputStream(allOutput.toByteArray()))
        assertEquals(setOf("book-1", "book-2"), all.books.map { it.id }.toSet())
        assertEquals(1, all.bookmarks.size)
        assertFalse(allOutput.toString(Charsets.UTF_8.name()).contains("resourceUri"))
        assertFalse(allOutput.toString(Charsets.UTF_8.name()).contains("credentials"))

        val oneOutput = ByteArrayOutputStream()
        archive.export("book-2", oneOutput)
        val one = ArchiveCodec().read(ByteArrayInputStream(oneOutput.toByteArray()))
        assertEquals(listOf("book-2"), one.books.map { it.id })
        assertTrue(one.bookmarks.isEmpty())
    }

    @Test
    fun malformedStageAndCommitLeaveLiveRecordsUntouched() = runBlocking {
        insertBook("book-1", "Before")
        database.recordsDao().insertLayout(layout("book-1"))
        val malformed = "{}".toByteArray(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { archive.stage(ByteArrayInputStream(malformed)) }
        }

        val valid = ByteArrayOutputStream()
        ArchiveCodec().write(document("book-1", "Imported"), valid)
        val staged = archive.stage(ByteArrayInputStream(valid.toByteArray()))
        assertEquals(1L, staged.report.added)
        val report = archive.commit(staged.id)
        assertEquals(1L, report.added)
        assertEquals("Before", database.recordsDao().recordBook("book-1")!!.title)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { archive.commit(staged.id) } }
        Unit
    }

    @Test
    fun outputFailureIsPropagatedAfterSnapshot() = runBlocking {
        insertBook("book-1", "Book")
        database.recordsDao().insertLayout(layout("book-1"))

        assertThrows(IOException::class.java) {
            runBlocking { archive.export(null, FailingOutputStream()) }
        }
        Unit
    }

    @Test
    fun snapshotIsReleasedBeforeProviderWriteAndRemainsInternallyConsistent() = runBlocking {
        insertBook("book-1", "Before")
        database.recordsDao().insertLayout(layout("book-1"))
        val output = UpdatingOutputStream {
            runBlocking {
                database.recordsDao().updateAttachedBook("book-1", "After", "Author", "layout-1")
            }
        }

        archive.export("book-1", output)

        val exported = ArchiveCodec().read(ByteArrayInputStream(output.toByteArray()))
        assertEquals("Before", exported.books.single().title)
        assertEquals("After", database.recordsDao().recordBook("book-1")!!.title)
    }

    @Test
    fun discardRemovesPrivateStageWithoutTouchingLiveRows() = runBlocking {
        insertBook("book-1", "Before")
        database.recordsDao().insertLayout(layout("book-1"))
        val valid = ByteArrayOutputStream()
        ArchiveCodec().write(document("book-1", "Imported"), valid)

        val staged = archive.stage(ByteArrayInputStream(valid.toByteArray()))
        archive.discard(staged.id)

        assertThrows(IllegalArgumentException::class.java) { runBlocking { archive.commit(staged.id) } }
        assertEquals("Before", database.recordsDao().recordBook("book-1")!!.title)
    }

    @Test
    fun cancellationCleansAStageCreatedBeforeCancellation() = runBlocking {
        val valid = ByteArrayOutputStream()
        ArchiveCodec().write(document("book-1", "Imported"), valid)
        val store = SlowStageStore()
        val cancellableArchive = RecordsArchive(database, staging = store)

        val job = launch {
            cancellableArchive.stage(ByteArrayInputStream(valid.toByteArray()))
        }
        store.started.await()
        job.cancel()
        job.join()

        withTimeout(1_000L) { store.discardedSignal.await() }
        assertTrue(store.discarded)
    }

    private suspend fun insertBook(id: String, title: String) {
        database.recordsDao().insertRecordBook(
            RecordBookEntity(id, null, title, "Author", "layout-1", 0L, 1L, null, null, null, null, null),
        )
    }

    private fun layout(bookId: String) = RecordLayoutEntity(bookId, "layout-1", "6:part-1:d60000;")

    private fun document(bookId: String, title: String) = ArchiveDocument(
        books = listOf(ArchiveBook(bookId, null, title, "Author", "layout-1")),
        layouts = listOf(ArchiveLayout(bookId, "layout-1", listOf(ArchivePart("part-1", 60000L)))),
    )

    private class FailingOutputStream : OutputStream() {
        override fun write(value: Int) = throw IOException("provider write failed")
        override fun write(buffer: ByteArray, offset: Int, length: Int) = throw IOException("provider write failed")
    }

    private class UpdatingOutputStream(private val onFirstWrite: () -> Unit) : ByteArrayOutputStream() {
        private var updated = false

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            if (!updated) {
                updated = true
                onFirstWrite()
            }
            super.write(buffer, offset, length)
        }
    }

    private class SlowStageStore : ArchiveStagingStore {
        val started = CompletableDeferred<Unit>()
        val discardedSignal = CompletableDeferred<Unit>()
        var discarded = false

        override suspend fun create(document: ArchiveDocument): String {
            started.complete(Unit)
            delay(100)
            return "opaque-stage"
        }

        override suspend fun read(stageId: String): ArchiveDocument? = null

        override suspend fun discard(stageId: String) {
            delay(10)
            discarded = true
            discardedSignal.complete(Unit)
        }
    }
}
