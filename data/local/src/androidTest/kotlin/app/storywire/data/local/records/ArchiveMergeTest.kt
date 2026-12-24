package app.storywire.data.local.records

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.model.records.EventKind
import app.storywire.model.records.OperationStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveMergeTest {
    private lateinit var database: StorywireDatabase
    private lateinit var archives: RecordsArchive

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), StorywireDatabase::class.java,
        ).build()
        archives = RecordsArchive(database)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun importingTheSameArchiveTwiceIsIdempotent() = runBlocking {
        val document = document("book-1", "Book")
        val first = archives.commit(archives.stage(ByteArrayInputStream(encoded(document))).id)
        val second = archives.commit(archives.stage(ByteArrayInputStream(encoded(document))).id)

        assertTrue(first.added > 0L)
        assertEquals(0L, second.added)
        assertEquals(first.added, second.unchanged)
    }

    @Test
    fun immutableLayoutConflictDoesNotPartiallyWriteAnotherBook() = runBlocking {
        val existing = document("book-1", "Before")
        archives.commit(archives.stage(ByteArrayInputStream(encoded(existing))).id)
        val conflicting = ArchiveDocument(
            books = listOf(
                ArchiveBook("book-1", null, "After", null, "layout-1"),
                ArchiveBook("book-2", null, "Other", null, "layout-1"),
            ),
            layouts = listOf(
                ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", 61_000L))),
                ArchiveLayout("book-2", "layout-1", listOf(ArchivePart("part-1", 60_000L))),
            ),
        )

        val report = archives.commit(archives.stage(ByteArrayInputStream(encoded(conflicting))).id)

        assertTrue(report.conflicting > 0L)
        assertEquals("Before", database.recordsDao().recordBook("book-1")!!.title)
        assertNull(database.recordsDao().recordBook("book-2"))
    }

    @Test
    fun editableBookmarkRequiresChoiceAndCanUseImportedValue() = runBlocking {
        archives.commit(archives.stage(ByteArrayInputStream(encoded(document("book-1", "Book")))).id)
        val imported = document("book-1", "Book").copy(
            bookmarks = listOf(
                document("book-1", "Book").bookmarks.single().copy(title = "Imported", updatedAtMs = 9L),
            ),
        )
        val stage = archives.stage(ByteArrayInputStream(encoded(imported)))

        assertTrue(archives.commit(stage.id).conflicting > 0L)
        archives.resolveBookmarkConflict(stage.id, "bookmark-1", useImported = true)
        assertTrue(archives.commit(stage.id).added > 0L)
        assertEquals("Imported", database.recordsDao().bookmark("bookmark-1")!!.title)
    }

    @Test
    fun pendingEventMayBeFinalizedButOlderOpenSessionCannotReopenClosedSession() = runBlocking {
        val open = historyDocument(endedAtMs = null, status = OperationStatus.PENDING)
        archives.commit(archives.stage(ByteArrayInputStream(encoded(open))).id)
        val completed = historyDocument(endedAtMs = 20L, status = OperationStatus.COMPLETED)
        val completedReport = archives.commit(archives.stage(ByteArrayInputStream(encoded(completed))).id)
        assertTrue(completedReport.added > 0L)
        assertEquals(20L, database.recordsDao().session("session-1")!!.endedAtMs)
        assertEquals(OperationStatus.COMPLETED.name, database.recordsDao().event("event-1")!!.status)

        val staleOpen = historyDocument(endedAtMs = null, status = OperationStatus.PENDING)
        archives.commit(archives.stage(ByteArrayInputStream(encoded(staleOpen))).id)
        assertEquals(20L, database.recordsDao().session("session-1")!!.endedAtMs)
    }

    @Test
    fun unknownPersonalBookIsRetainedAsUnmatchedWithoutCatalogLink() = runBlocking {
        val report = archives.commit(archives.stage(ByteArrayInputStream(encoded(document("foreign", "Foreign")))).id)

        assertEquals(1L, report.unmatched)
        assertEquals(null, database.recordsDao().recordBook("foreign")!!.catalogBookId)
    }

    @Test
    fun unresolvedBookmarkConflictDoesNotPartiallyWriteAnyOtherRecordType() = runBlocking {
        archives.commit(archives.stage(ByteArrayInputStream(encoded(document("book-1", "Book")))).id)
        val stage = archives.stage(ByteArrayInputStream(encoded(documentWithBookmarkConflict("Imported"))))

        assertTrue(archives.commit(stage.id).conflicting > 0L)
        assertNull(database.recordsDao().recordBook("book-new"))
        assertNull(database.recordsDao().session("session-new"))
        assertNull(database.recordsDao().event("event-new"))
        assertEquals("Title", database.recordsDao().bookmark("bookmark-1")!!.title)
    }

    @Test
    fun concurrentBookmarkEditAfterDecisionRejectsWithoutPartialWrites() = runBlocking {
        archives.commit(archives.stage(ByteArrayInputStream(encoded(document("book-1", "Book")))).id)
        val stage = archives.stage(ByteArrayInputStream(encoded(documentWithBookmarkConflict("Imported"))))
        archives.resolveBookmarkConflict(stage.id, "bookmark-1", useImported = true)
        val current = database.recordsDao().bookmark("bookmark-1")!!
        database.recordsDao().putBookmark(current.copy(title = "Local edit", updatedAtMs = 8L))

        assertTrue(archives.commit(stage.id).conflicting > 0L)
        assertNull(database.recordsDao().recordBook("book-new"))
        assertNull(database.recordsDao().session("session-new"))
        assertNull(database.recordsDao().event("event-new"))
        assertEquals("Local edit", database.recordsDao().bookmark("bookmark-1")!!.title)
    }

    @Test
    fun nullBookmarkChoiceSnapshotRejectsDirectMergeWithoutPartialWrites() = runBlocking {
        archives.commit(archives.stage(ByteArrayInputStream(encoded(document("book-1", "Book")))).id)
        val imported = documentWithBookmarkConflict("Imported")

        val report = ArchiveMerger(database).merge(
            imported,
            mapOf("bookmark-1" to BookmarkConflictChoice(useImported = true, expected = null)),
        )

        assertTrue(report.conflicting > 0L)
        assertNull(database.recordsDao().recordBook("book-new"))
        assertNull(database.recordsDao().session("session-new"))
        assertNull(database.recordsDao().event("event-new"))
        assertEquals("Title", database.recordsDao().bookmark("bookmark-1")!!.title)
    }

    @Test
    fun deletingBookmarkAfterDecisionIsConflictRatherThanReimport() = runBlocking {
        archives.commit(archives.stage(ByteArrayInputStream(encoded(document("book-1", "Book")))).id)
        val stage = archives.stage(ByteArrayInputStream(encoded(documentWithBookmarkConflict("Imported"))))
        archives.resolveBookmarkConflict(stage.id, "bookmark-1", useImported = true)
        database.recordsDao().deleteBookmark("bookmark-1")

        assertTrue(archives.commit(stage.id).conflicting > 0L)
        assertNull(database.recordsDao().recordBook("book-new"))
        assertNull(database.recordsDao().session("session-new"))
        assertNull(database.recordsDao().event("event-new"))
        assertNull(database.recordsDao().bookmark("bookmark-1"))
    }

    private fun encoded(document: ArchiveDocument): ByteArray {
        val output = ByteArrayOutputStream()
        runBlocking { ArchiveCodec().write(document, output) }
        return output.toByteArray()
    }

    private fun document(bookId: String, title: String) = ArchiveDocument(
        books = listOf(ArchiveBook(bookId, null, title, "Author", "layout-1")),
        layouts = listOf(ArchiveLayout(bookId, "layout-1", listOf(ArchivePart("part-1", 60_000L)))),
        bookmarks = listOf(
            ArchiveBookmark(
                "bookmark-1", ArchivePosition(bookId, "part-1", 5_000L, 5_000L, "layout-1"),
                "Title", "Note", 1L, 1L,
            ),
        ),
    )

    private fun historyDocument(endedAtMs: Long?, status: OperationStatus) = ArchiveDocument(
        books = listOf(ArchiveBook("book-1", null, "Book", "Author", "layout-1")),
        layouts = listOf(ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", 60_000L)))),
        sessions = listOf(ArchiveSession("session-1", "book-1", 10L, endedAtMs, false, false, 99L)),
        events = listOf(
            ArchiveEvent(
                "event-1", "session-1", 1L, 20L, EventKind.SEEK,
                ArchivePosition("book-1", "part-1", 1_000L, 1_000L, "layout-1"),
                ArchivePosition("book-1", "part-1", 2_000L, 2_000L, "layout-1"),
                if (status == OperationStatus.PENDING) null else ArchivePosition("book-1", "part-1", 2_000L, 2_000L, "layout-1"),
                status, null, null,
            ),
        ),
    )

    private fun documentWithBookmarkConflict(title: String) = ArchiveDocument(
        books = listOf(
            ArchiveBook("book-1", null, "Book", "Author", "layout-1"),
            ArchiveBook("book-new", null, "New", "Author", "layout-1"),
        ),
        layouts = listOf(
            ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", 60_000L))),
            ArchiveLayout("book-new", "layout-1", listOf(ArchivePart("part-1", 60_000L))),
        ),
        bookmarks = listOf(
            ArchiveBookmark(
                "bookmark-1", ArchivePosition("book-1", "part-1", 5_000L, 5_000L, "layout-1"),
                title, "Note", 1L, 9L,
            ),
        ),
        sessions = listOf(ArchiveSession("session-new", "book-new", 1L, null, false, false, 1L)),
        events = listOf(
            ArchiveEvent(
                "event-new", "session-new", 1L, 2L, EventKind.START,
                ArchivePosition("book-new", "part-1", 0L, 0L, "layout-1"),
                null, null, OperationStatus.COMPLETED, null, null,
            ),
        ),
    )
}
