package app.storywire.data.local.records

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.data.local.db.BookEntity
import app.storywire.data.local.db.BookPartEntity
import app.storywire.data.local.db.BookmarkEntity
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.data.local.db.RecordBookEntity
import app.storywire.data.local.db.RecordLayoutEntity
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordLinkerTest {
    private lateinit var database: StorywireDatabase
    private lateinit var linker: RecordLinker

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), StorywireDatabase::class.java,
        ).build()
        linker = RecordLinker(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun validLinkPersistsMappingAndOnlyUpdatesExplicitCatalogAssociation() = runBlocking {
        val source = sourceRecord()
        val target = catalogBook()
        database.recordsDao().insertRecordBook(source)
        database.recordsDao().insertLayout(sourceLayout(source.id))
        database.recordsDao().putBookmark(
            BookmarkEntity(
                id = "bookmark-1",
                recordBookId = source.id,
                partId = "source-1",
                offsetMs = 4_000L,
                wholeBookMs = 4_000L,
                layoutRevision = source.currentLayoutRevision,
                title = "Saved",
                note = "Keep this",
                createdAtMs = 1L,
                updatedAtMs = 1L,
            ),
        )
        database.catalogDao().saveAggregate(
            target,
            targetParts(target.id),
            emptyList(),
        )

        val result = linker.link(
            source.id,
            target.id,
            mapOf("source-1" to "target-1", "source-2" to "target-2"),
        )

        assertTrue(result.isSuccess)
        assertEquals(target.id, database.recordsDao().recordBook(source.id)!!.catalogBookId)
        assertEquals(source.title, database.recordsDao().recordBook(source.id)!!.title)
        assertEquals(source.currentLayoutRevision, database.recordsDao().recordBook(source.id)!!.currentLayoutRevision)
        assertEquals(sourceLayout(source.id), database.recordsDao().layout(source.id, source.currentLayoutRevision))
        assertEquals("Keep this", database.recordsDao().bookmark("bookmark-1")!!.note)
        assertEquals(
            RecordLink(
                recordBookId = source.id,
                catalogBookId = target.id,
                sourceRevision = source.currentLayoutRevision,
                targetRevision = targetLayout().revision,
                sourceToTargetPartIds = mapOf("source-1" to "target-1", "source-2" to "target-2"),
            ),
            linker.linkForRecord(source.id),
        )
    }

    @Test
    fun unknownRecordOrCatalogDoesNotWriteAnything() = runBlocking {
        val source = sourceRecord()
        database.recordsDao().insertRecordBook(source)
        database.recordsDao().insertLayout(sourceLayout(source.id))

        assertTrue(linker.link("missing-record", "catalog-1", validMapping()).isFailure)
        assertTrue(linker.link(source.id, "missing-catalog", validMapping()).isFailure)

        assertNull(database.recordsDao().recordBook(source.id)!!.catalogBookId)
        assertNull(linker.linkForRecord(source.id))
    }

    @Test
    fun duplicateTargetMappingIsRejectedBeforeCatalogAssociation() = runBlocking {
        insertFixtures()

        val result = linker.link(
            "record-1",
            "catalog-1",
            mapOf("source-1" to "target-1", "source-2" to "target-1"),
        )

        assertTrue(result.isFailure)
        assertNull(database.recordsDao().recordBook("record-1")!!.catalogBookId)
        assertNull(linker.linkForRecord("record-1"))
    }

    @Test
    fun partialMappingIsRejectedBeforeCatalogAssociation() = runBlocking {
        insertFixtures()

        val result = linker.link("record-1", "catalog-1", mapOf("source-1" to "target-1"))

        assertTrue(result.isFailure)
        assertNull(database.recordsDao().recordBook("record-1")!!.catalogBookId)
        assertNull(linker.linkForRecord("record-1"))
    }

    @Test
    fun unknownMappedPartIsRejectedBeforeCatalogAssociation() = runBlocking {
        insertFixtures()

        val result = linker.link(
            "record-1",
            "catalog-1",
            mapOf("source-1" to "target-1", "source-2" to "missing-target"),
        )

        assertTrue(result.isFailure)
        assertNull(database.recordsDao().recordBook("record-1")!!.catalogBookId)
        assertNull(linker.linkForRecord("record-1"))
    }

    @Test
    fun targetDurationThatCannotRepresentSourceEndpointIsRejected() = runBlocking {
        val source = sourceRecord()
        val targetDurations = listOf(2_000L, 12_000L)
        val target = catalogBook(targetDurations = targetDurations)
        database.recordsDao().insertRecordBook(source)
        database.recordsDao().insertLayout(sourceLayout(source.id))
        database.catalogDao().saveAggregate(target, targetParts(target.id, targetDurations), emptyList())

        val result = linker.link(source.id, target.id, validMapping())

        assertTrue(result.isFailure)
        assertNull(database.recordsDao().recordBook(source.id)!!.catalogBookId)
        assertNull(linker.linkForRecord(source.id))
    }

    @Test
    fun identicalLinkIsIdempotentAndConflictingMappingIsRejected() = runBlocking {
        insertFixtures()
        val mapping = validMapping()

        assertTrue(linker.link("record-1", "catalog-1", mapping).isSuccess)
        assertTrue(linker.link("record-1", "catalog-1", mapping).isSuccess)
        assertTrue(
            linker.link(
                "record-1",
                "catalog-1",
                mapOf("source-1" to "target-2", "source-2" to "target-1"),
            ).isFailure,
        )
        assertEquals(mapping, linker.linkForRecord("record-1")!!.sourceToTargetPartIds)
    }

    @Test
    fun identicalLinkRestoresAssociationAfterAnExplicitDetach() = runBlocking {
        insertFixtures()
        val mapping = validMapping()
        assertTrue(linker.link("record-1", "catalog-1", mapping).isSuccess)
        database.recordsDao().detach(setOf("catalog-1"))
        assertNull(database.recordsDao().recordBook("record-1")!!.catalogBookId)

        val result = linker.link("record-1", "catalog-1", mapping)

        assertTrue(result.isSuccess)
        assertEquals("catalog-1", database.recordsDao().recordBook("record-1")!!.catalogBookId)
        assertEquals(mapping, linker.linkForRecord("record-1")!!.sourceToTargetPartIds)
    }

    @Test
    fun catalogAlreadyLinkedCannotCausePartialWriteToSecondRecord() = runBlocking {
        insertFixtures()
        val second = sourceRecord(id = "record-2")
        database.recordsDao().insertRecordBook(second)
        database.recordsDao().insertLayout(sourceLayout(second.id))
        assertTrue(linker.link("record-1", "catalog-1", validMapping()).isSuccess)

        val result = linker.link("record-2", "catalog-1", validMapping())

        assertTrue(result.isFailure)
        assertNull(database.recordsDao().recordBook("record-2")!!.catalogBookId)
        assertNull(linker.linkForRecord("record-2"))
        assertNotNull(linker.linkForRecord("record-1"))
    }

    @Test
    fun existingCatalogAssociationCannotBeHijackedWithoutAnApprovedLink() = runBlocking {
        insertFixtures()
        val second = sourceRecord(id = "record-2")
        database.recordsDao().insertRecordBook(second)
        database.recordsDao().insertLayout(sourceLayout(second.id))
        assertEquals(1, database.recordsDao().replaceCatalogBookAssociation("record-1", "catalog-1"))

        val result = linker.link("record-2", "catalog-1", validMapping())

        assertTrue(result.isFailure)
        assertNull(database.recordsDao().recordBook("record-2")!!.catalogBookId)
        assertNull(linker.linkForRecord("record-2"))
    }

    @Test
    fun deletedCatalogBookMakesItsStaleApprovalRelinkable() = runBlocking {
        insertFixtures()
        assertTrue(linker.link("record-1", "catalog-1", validMapping()).isSuccess)
        database.catalogDao().deleteBook("catalog-1")
        val replacement = catalogBook(id = "catalog-2")
        database.catalogDao().saveAggregate(replacement, targetParts(replacement.id), emptyList())

        val result = linker.link("record-1", replacement.id, validMapping())

        assertTrue(result.isSuccess)
        assertEquals(replacement.id, database.recordsDao().recordBook("record-1")!!.catalogBookId)
        assertEquals(replacement.id, linker.linkForRecord("record-1")!!.catalogBookId)
    }

    @Test
    fun approvedLinkSurvivesDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(REOPEN_DB)
        database.close()
        database = Room.databaseBuilder(context, StorywireDatabase::class.java, REOPEN_DB).build()
        linker = RecordLinker(database)
        insertFixtures()
        assertTrue(linker.link("record-1", "catalog-1", validMapping()).isSuccess)
        database.close()

        database = Room.databaseBuilder(context, StorywireDatabase::class.java, REOPEN_DB).build()
        linker = RecordLinker(database)
        val persisted = linker.linkForRecord("record-1")

        assertEquals(validMapping(), persisted!!.sourceToTargetPartIds)
        assertEquals("catalog-1", database.recordsDao().recordBook("record-1")!!.catalogBookId)
        database.close()
        context.deleteDatabase(REOPEN_DB)
        Unit
    }

    private suspend fun insertFixtures() {
        val source = sourceRecord(id = "record-1")
        val target = catalogBook()
        database.recordsDao().insertRecordBook(source)
        database.recordsDao().insertLayout(sourceLayout(source.id))
        database.catalogDao().saveAggregate(target, targetParts(target.id), emptyList())
    }

    private fun sourceRecord(id: String = "record-1"): RecordBookEntity {
        val layout = sourceLayout(id)
        return RecordBookEntity(
            id = id,
            catalogBookId = null,
            title = "Imported title",
            author = "Imported author",
            currentLayoutRevision = layout.revision,
            historyGeneration = 7L,
            nextSessionOrdinal = 3L,
            legacyPartId = null,
            legacyOffsetMs = null,
            legacyWholeBookMs = null,
            legacyLayoutRevision = null,
            legacyUpdatedAtMs = null,
        )
    }

    private fun sourceLayout(recordBookId: String): RecordLayoutEntity {
        val layout = MediaLayout.fromParts(
            listOf(LayoutPart("source-1", 5_000L), LayoutPart("source-2", 10_000L)),
        )
        return RecordLayoutEntity(recordBookId, layout.revision, encode(layout.parts))
    }

    private fun targetLayout(targetDurations: List<Long> = listOf(6_000L, 11_000L)): MediaLayout =
        MediaLayout.fromParts(
            targetDurations.mapIndexed { index, duration -> LayoutPart("target-${index + 1}", duration) },
        )

    private fun catalogBook(
        id: String = "catalog-1",
        targetDurations: List<Long> = listOf(6_000L, 11_000L),
    ) =
        BookEntity(
            id = id,
            title = "Catalog title",
            author = "Catalog author",
            seriesName = null,
            seriesPosition = null,
            description = null,
            coverUri = null,
            totalDurationMs = targetDurations.sum(),
            addedAtMs = 1L,
            lastPlayedAtMs = null,
        )

    private fun targetParts(bookId: String, targetDurations: List<Long> = listOf(6_000L, 11_000L)) =
        targetDurations.mapIndexed { index, duration ->
            BookPartEntity(
                id = "target-${index + 1}",
                bookId = bookId,
                title = "Target part ${index + 1}",
                partIndex = index,
                durationMs = duration,
                resourceKind = "LOCAL",
                resourceUri = "content://target/${index + 1}",
                resourceHeadersJson = null,
            )
        }

    private fun validMapping() = mapOf("source-1" to "target-1", "source-2" to "target-2")

    private fun encode(parts: List<LayoutPart>): String = buildString {
        parts.forEach { part ->
            append(part.id.length)
            append(':')
            append(part.id)
            append(':')
            append(part.durationMs?.let { "d$it" } ?: "u")
            append(';')
        }
    }

    private companion object {
        const val REOPEN_DB = "record-link-reopen.db"
    }
}
