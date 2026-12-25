package app.storywire.data.local.db

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.storywire.data.local.CatalogMapper
import app.storywire.data.local.records.RoomRecordsRepository
import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackProgress
import app.storywire.model.PlaybackResource
import app.storywire.model.records.Bookmark
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.SavedPosition
import java.util.ArrayDeque
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordsPersistenceTest {
    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        StorywireDatabase::class.java,
    )

    private lateinit var database: StorywireDatabase
    private lateinit var records: RoomRecordsRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            StorywireDatabase::class.java,
        ).build()
        val ids = ArrayDeque(listOf("personal-1", "personal-2", "personal-3"))
        records = RoomRecordsRepository(database) { ids.removeFirst() }
    }

    @After
    fun tearDown() {
        database.close()
        ApplicationProvider.getApplicationContext<Context>().deleteDatabase(MIGRATED_DB)
    }

    @Test
    fun migratedBookmarkAndOldLayoutSurviveCatalogReplacementAndDeletion() = runBlocking {
        database.close()
        migrationHelper.createDatabase(MIGRATED_DB, 3).apply {
            execSQL(
                """
                INSERT INTO books (id, title, author, seriesName, seriesPosition, description,
                    coverUri, totalDurationMs, addedAtMs, lastPlayedAtMs,
                    sourceConnectionId, sourceUserId, sourceLibraryId, sourceItemId)
                VALUES ('catalog-1', 'Multipart Book', 'Author', NULL, NULL, NULL,
                    NULL, 180000, 10, 42, NULL, NULL, NULL, NULL)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO book_parts (id, bookId, title, partIndex, durationMs,
                    resourceKind, resourceUri, resourceHeadersJson)
                VALUES ('part-1', 'catalog-1', 'part-1', 0, 60000,
                            'LOCAL', 'content://fixture/part-1', NULL),
                       ('part-2', 'catalog-1', 'part-2', 1, 120000,
                            'LOCAL', 'content://fixture/part-2', NULL)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO progress (bookId, positionMs, durationMs, isComplete, updatedAtMs,
                    partIndex, partPositionMs)
                VALUES ('catalog-1', 65000, 180000, 0, 42, 1, 5000)
                """.trimIndent(),
            )
            close()
        }
        migrationHelper.runMigrationsAndValidate(
            MIGRATED_DB,
            4,
            true,
            StorywireDatabase.MIGRATION_3_4,
        ).close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.databaseBuilder(context, StorywireDatabase::class.java, MIGRATED_DB)
            .addMigrations(
                StorywireDatabase.MIGRATION_3_4,
                StorywireDatabase.MIGRATION_4_5,
                StorywireDatabase.MIGRATION_5_6,
                StorywireDatabase.MIGRATION_6_7,
                StorywireDatabase.MIGRATION_7_8,
                StorywireDatabase.MIGRATION_8_9,
                StorywireDatabase.MIGRATION_9_10,
                StorywireDatabase.MIGRATION_10_11,
                StorywireDatabase.MIGRATION_11_12,
                StorywireDatabase.MIGRATION_12_13,
            )
            .build()
        records = RoomRecordsRepository(database) { "personal-migrated" }
        val book = CatalogMapper.toDomain(database.catalogDao().bookWithRelations("catalog-1")!!)
        val personal = records.attach(book)
        records.putBookmark(fixtureBookmark(personal.id))

        val replacement = book.copy(
            parts = listOf(fixturePart("replacement", 0, 180_000L)),
            totalDurationMs = 180_000L,
        )
        database.catalogDao().replaceAggregate(
            replacement.toBookEntity(),
            replacement.parts.map { it.toPartEntity(replacement.id) },
            emptyList(),
        )
        assertEquals(
            65_000L,
            database.catalogDao().bookWithRelations(book.id)!!.progress.single().positionMs,
        )
        records.attach(replacement)
        records.detach(setOf(book.id))
        database.catalogDao().deleteBook(book.id)

        assertEquals(1, records.bookmarks(personal.id).first().size)
        assertNull(records.retainedBooks().single().catalogBookId)
        assertEquals(2, database.recordsDao().layouts(personal.id).map { it.revision }.distinct().size)
    }

    @Test
    fun clearHistoryRejectsLateWritesFromTheOldGeneration() = runBlocking {
        val personal = attachFixture()
        val generation = records.beginSession(fixtureSession(personal.id, "session-1"))
        assertTrue(records.append(fixtureEvent("event-1", "session-1", 1L), generation, null))

        val nextGeneration = records.clearHistory(personal.id)

        assertEquals(generation + 1L, nextGeneration)
        assertFalse(records.append(fixtureEvent("late", "session-1", 2L), generation, null))
        assertTrue(records.sessions(personal.id, null, 50).isEmpty())
    }

    @Test
    fun summariesIncludeMiddleMovesAndPauseBoundariesButSkipIntermediateCheckpoints() = runBlocking {
        val personal = attachFixture()
        val generation = records.beginSession(fixtureSession(personal.id, "session"))
        val kinds = listOf(EventKind.START, EventKind.CHECKPOINT, EventKind.SEEK, EventKind.PAUSE, EventKind.RESUME, EventKind.CHECKPOINT)
        for ((index, kind) in kinds.withIndex()) {
            val event = fixtureEvent("event-$index", "session", index + 1L).copy(kind = kind)
            assertTrue(records.append(event, generation, null))
        }
        val summary = records.sessionSummaryEvents(listOf("session")).getValue("session")
        assertEquals(listOf(1L, 3L, 4L, 5L, 6L), summary.map { it.sequence })
    }

    @Test
    fun duplicateEventIsIdempotentButSequenceCollisionIsRejected() = runBlocking {
        val personal = attachFixture()
        val generation = records.beginSession(fixtureSession(personal.id, "session-1"))
        val event = fixtureEvent("event-1", "session-1", 1L)

        assertTrue(records.append(event, generation, null))
        assertTrue(records.append(event, generation, null))
        assertFalse(records.append(event.copy(id = "different-id"), generation, null))
        assertEquals(listOf(event), records.events("session-1", 0L, 50))
    }

    @Test
    fun historyWriteCannotUpdateAnotherCatalogBooksProgress() = runBlocking {
        val personal = attachFixture()
        val other = fixtureBook().copy(id = "catalog-2")
        saveCatalog(other)
        val generation = records.beginSession(fixtureSession(personal.id, "session-1"))
        val unrelatedProgress = PlaybackProgress("catalog-2", 500L, 180_000L, false, 9L, 0, 500L)

        assertFalse(
            records.append(
                fixtureEvent("event-1", "session-1", 1L),
                generation,
                unrelatedProgress,
            ),
        )
        assertTrue(records.events("session-1", 0L, 50).isEmpty())
        assertTrue(database.catalogDao().bookWithRelations("catalog-2")!!.progress.isEmpty())
    }

    @Test
    fun bookmarkRejectsAPartMissingFromItsLayoutSnapshot() = runBlocking {
        val personal = attachFixture()
        val bookmark = fixtureBookmark(personal.id).copy(
            position = fixturePosition(personal.id, "missing", 5_000L, 65_000L),
        )

        try {
            records.putBookmark(bookmark)
            fail("Expected an invalid saved position to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: this coordinate cannot be recovered from the referenced snapshot.
        }
        assertTrue(records.bookmarks(personal.id).first().isEmpty())
    }

    @Test
    fun bookmarkEditCannotRewriteItsCapturedPosition() = runBlocking {
        val personal = attachFixture()
        val bookmark = fixtureBookmark(personal.id)
        records.putBookmark(bookmark)

        try {
            records.putBookmark(
                bookmark.copy(
                    position = bookmark.position.copy(offsetMs = 6_000L),
                    title = "Changed title",
                    updatedAtMs = 30L,
                ),
            )
            fail("Expected bookmark coordinates to remain immutable")
        } catch (_: IllegalArgumentException) {
            // Expected: editing metadata cannot move a saved position.
        }
        assertEquals(bookmark, records.bookmarks(personal.id).first().single())
    }

    @Test
    fun finishFinalizesPendingEventAndProgressOnlyOnce() = runBlocking {
        val book = fixtureBook()
        saveCatalog(book)
        val personal = records.attach(book)
        val generation = records.beginSession(fixtureSession(personal.id, "session-1"))
        val pending = fixtureEvent("seek-1", "session-1", 1L, OperationStatus.PENDING)
        assertTrue(records.append(pending, generation, null))
        val completed = pending.copy(
            actual = fixturePosition(personal.id, "part-2", 7_000L, 67_000L),
            status = OperationStatus.COMPLETED,
        )
        val progress = PlaybackProgress(book.id, 67_000L, 180_000L, false, 99L, 1, 7_000L)

        assertTrue(records.finish(completed, generation, progress))
        assertTrue(records.finish(completed, generation, progress.copy(positionMs = 1L)))
        assertFalse(
            records.finish(
                completed.copy(actual = completed.actual!!.copy(offsetMs = 9_000L)),
                generation,
                progress.copy(positionMs = 69_000L),
            ),
        )

        val savedProgress = database.catalogDao().bookWithRelations(book.id)!!.progress.single()
        assertEquals(67_000L, savedProgress.positionMs)
        assertEquals(completed, records.events("session-1", 0L, 50).single())
    }

    @Test
    fun sessionPagingUsesInsertionOrdinalWhenWallClockMovesBackward() = runBlocking {
        val personal = attachFixture()
        records.beginSession(fixtureSession(personal.id, "first", startedAtMs = 2_000L))
        records.beginSession(fixtureSession(personal.id, "second", startedAtMs = 1_000L))

        val newest = records.sessions(personal.id, null, 1).single()
        val older = records.sessions(personal.id, newest.sessionOrdinal, 1).single()

        assertEquals("second", newest.id)
        assertEquals("first", older.id)
        assertTrue(newest.sessionOrdinal > older.sessionOrdinal)
    }

    @Test
    fun startupInterruptionClosesOpenSessionsAndPendingOperations() = runBlocking {
        val personal = attachFixture()
        val generation = records.beginSession(fixtureSession(personal.id, "session-1"))
        val pending = fixtureEvent("seek-1", "session-1", 1L, OperationStatus.PENDING)
        assertTrue(records.append(pending, generation, null))

        records.interruptOpenSessions(9_000L)

        val session = records.sessions(personal.id, null, 1).single()
        assertEquals(9_000L, session.endedAtMs)
        assertTrue(session.interrupted)
        assertEquals(OperationStatus.INTERRUPTED, records.events(session.id, 0L, 1).single().status)
    }

    @Test
    fun detachedSameTitleDoesNotAutomaticallyRebindToAnotherCatalogBook() = runBlocking {
        val first = fixtureBook()
        saveCatalog(first)
        val original = records.attach(first)
        records.detach(setOf(first.id))

        val otherCatalogBook = first.copy(id = "catalog-2")
        saveCatalog(otherCatalogBook)
        val separate = records.attach(otherCatalogBook)

        assertEquals("personal-1", original.id)
        assertEquals("personal-2", separate.id)
        assertFalse(original.id == separate.id)
    }

    @Test
    fun attachingSnapshotsLegacyResumeWithoutInventingAHistorySession() = runBlocking {
        val book = fixtureBook().copy(
            progress = PlaybackProgress("catalog-1", 65_000L, 180_000L, false, 42L, 1, 5_000L),
        )
        saveCatalog(book)

        val personal = records.attach(book)
        val row = database.recordsDao().recordBook(personal.id)!!

        assertEquals("part-2", personal.legacyRecovery?.position?.partId)
        assertEquals(42L, personal.legacyRecovery?.updatedAtMs)
        assertEquals("part-2", row.legacyPartId)
        assertEquals(5_000L, row.legacyOffsetMs)
        assertEquals(65_000L, row.legacyWholeBookMs)
        assertEquals(42L, row.legacyUpdatedAtMs)
        assertTrue(records.sessions(personal.id, null, 50).isEmpty())
    }

    @Test
    fun embeddedChaptersFollowOnlyTheSameSingleAudioPart() = runBlocking {
        val book = fixtureBook().let { it.copy(parts = it.parts.take(1)) }
        val part = book.parts.single().toPartEntity(book.id)
        val marker = ChapterEntity("chapter", book.id, "Opening", 0L, 60000L, 0)
        val dao = database.catalogDao()
        saveCatalog(book)
        dao.cacheEmbeddedChapters(part, listOf(marker))
        dao.replaceAggregate(book.toBookEntity(), listOf(part), emptyList())
        assertEquals(listOf(marker), dao.bookWithRelations(book.id)?.chapters)

        val supplied = marker.copy(title = "From server")
        dao.replaceAggregate(book.toBookEntity(), listOf(part), listOf(supplied))
        dao.cacheEmbeddedChapters(part, listOf(marker))
        assertEquals(listOf(supplied), dao.bookWithRelations(book.id)?.chapters)

        dao.replaceAggregate(book.toBookEntity(), listOf(part.copy(id = "replacement")), emptyList())
        dao.cacheEmbeddedChapters(part, listOf(marker))
        assertTrue(requireNotNull(dao.bookWithRelations(book.id)).chapters.isEmpty())
        dao.deleteBook(book.id)
        dao.cacheEmbeddedChapters(part, listOf(marker))
        assertNull(dao.bookWithRelations(book.id))
    }

    private suspend fun attachFixture() = fixtureBook().let { book ->
        saveCatalog(book)
        records.attach(book)
    }

    private suspend fun saveCatalog(book: Book) {
        database.catalogDao().saveAggregate(
            book.toBookEntity(),
            book.parts.map { it.toPartEntity(book.id) },
            emptyList(),
        )
        book.progress?.let { database.catalogDao().upsertProgress(it.toProgressEntity()) }
    }

    private fun fixtureBook() = Book(
        id = "catalog-1",
        title = "Multipart Book",
        author = "Author",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 180_000L,
        parts = listOf(fixturePart("part-1", 0, 60_000L), fixturePart("part-2", 1, 120_000L)),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 10L,
        lastPlayedAtMs = null,
    )

    private fun fixturePart(id: String, index: Int, durationMs: Long) = BookPart(
        id = id,
        title = id,
        index = index,
        durationMs = durationMs,
        resource = PlaybackResource.Local(Uri.parse("content://fixture/$id")),
    )

    private fun fixtureBookmark(recordBookId: String) = Bookmark(
        id = "bookmark-1",
        position = fixturePosition(recordBookId, "part-2", 5_000L, 65_000L),
        title = "Keep this",
        note = "A durable note",
        createdAtMs = 20L,
        updatedAtMs = 20L,
    )

    private fun fixtureSession(recordBookId: String, id: String, startedAtMs: Long = 1_000L) =
        HistorySession(id, recordBookId, startedAtMs, null, false, false)

    private fun fixtureEvent(
        id: String,
        sessionId: String,
        sequence: Long,
        status: OperationStatus = OperationStatus.COMPLETED,
    ) = HistoryEvent(
        id = id,
        sessionId = sessionId,
        sequence = sequence,
        atMs = 1_100L + sequence,
        kind = EventKind.SEEK,
        origin = fixturePosition("personal-1", "part-1", 10_000L, 10_000L),
        requested = fixturePosition("personal-1", "part-2", 5_000L, 65_000L),
        actual = if (status == OperationStatus.PENDING) null else
            fixturePosition("personal-1", "part-2", 5_000L, 65_000L),
        status = status,
        reason = null,
        relatedEventId = null,
    )

    private fun fixturePosition(
        recordBookId: String,
        partId: String,
        offsetMs: Long,
        wholeBookMs: Long,
    ): SavedPosition {
        val layout = app.storywire.model.records.MediaLayout.fromParts(
            listOf(
                app.storywire.model.records.LayoutPart("part-1", 60_000L),
                app.storywire.model.records.LayoutPart("part-2", 120_000L),
            ),
        )
        return SavedPosition(recordBookId, partId, offsetMs, wholeBookMs, layout.revision)
    }

    private fun Book.toBookEntity() = BookEntity(
        id, title, author, seriesName, seriesPosition, description, null, totalDurationMs,
        addedAtMs, lastPlayedAtMs,
    )

    private fun BookPart.toPartEntity(bookId: String) = BookPartEntity(
        id, bookId, title, index, durationMs, "LOCAL", (resource as PlaybackResource.Local).uri.toString(), null,
    )

    private fun PlaybackProgress.toProgressEntity() = ProgressEntity(
        bookId, positionMs, durationMs, isComplete, updatedAtMs, partIndex, partPositionMs,
    )

    private companion object {
        const val MIGRATED_DB = "records-persistence-migration.db"
    }
}
