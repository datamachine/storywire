package com.omnitome.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omnitome.model.source.RemoteBrowseFilter
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.SourceAccount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceIndexPersistenceTest {
    private lateinit var db: OmnitomeDatabase
    private lateinit var dao: SourceIndexDao
    private lateinit var libraryDao: SourceIndexLibraryDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OmnitomeDatabase::class.java).build()
        dao = db.sourceIndexDao()
        libraryDao = db.sourceIndexLibraryDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun replaceIsolatesAccountsAndLibraries() = runBlocking {
        val primary = book("conn", "user", "lib", "item-1", "Dune", "Frank Herbert", "Dune", listOf("Sci-Fi"))
        val otherLibrary = book("conn", "user", "other", "item-2", "Other", "Someone", null, emptyList())
        val otherAccount = book("conn-2", "user", "lib", "item-3", "Elsewhere", "Nobody", null, emptyList())

        dao.replaceLibrary(listOf(primary), sync("conn", "user", "lib"))
        dao.replaceLibrary(listOf(otherLibrary), sync("conn", "user", "other"))
        dao.replaceLibrary(listOf(otherAccount), sync("conn-2", "user", "lib"))

        val rows = dao.observeLibrary("conn", "user", "lib").first()
        assertEquals(listOf("Dune"), rows.map { it.title })
    }

    @Test
    fun replaceReplacesRatherThanAppends() = runBlocking {
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "a", "Old", null, null, emptyList())), sync("conn", "user", "lib"))
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "b", "New", null, null, emptyList())), sync("conn", "user", "lib"))

        val rows = dao.observeLibrary("conn", "user", "lib").first()
        assertEquals(listOf("New"), rows.map { it.title })
        assertEquals(1L, dao.lastSuccessAtMs("conn", "user", "lib"))
    }

    @Test
    fun searchMatchesTitleAuthorSeriesAndTagsCaseInsensitively() = runBlocking {
        val dune = book("conn", "user", "lib", "a", "Dune", "Frank Herbert", "Chronicles", listOf("Sci-Fi"))
        dao.replaceLibrary(listOf(dune), sync("conn", "user", "lib"))

        assertEquals(1, dao.search("conn", "user", "lib", pattern("dune")).first().size)
        assertEquals(1, dao.search("conn", "user", "lib", pattern("FRANK")).first().size)
        assertEquals(1, dao.search("conn", "user", "lib", pattern("chronicles")).first().size)
        assertEquals(1, dao.search("conn", "user", "lib", pattern("sci-fi")).first().size)
        assertTrue(dao.search("conn", "user", "lib", pattern("missing")).first().isEmpty())
    }

    @Test
    fun searchTreatsWildcardsLiterally() = runBlocking {
        val book = book("conn", "user", "lib", "a", "100% Done", null, null, emptyList())
        dao.replaceLibrary(listOf(book), sync("conn", "user", "lib"))

        assertEquals(1, dao.search("conn", "user", "lib", "%100\\% done%").first().size)
        assertTrue(dao.search("conn", "user", "lib", "%100x done%").first().isEmpty())
    }

    @Test
    fun deleteForAccountClearsRowsAndSync() = runBlocking {
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "a", "Dune", null, null, emptyList())), sync("conn", "user", "lib"))

        dao.deleteForAccount("conn")

        assertTrue(dao.observeLibrary("conn", "user", "lib").first().isEmpty())
        assertEquals(null, dao.lastSuccessAtMs("conn", "user", "lib"))
    }

    @Test
    fun combinedQueryFiltersEnabledLibrariesAndEscapesSearchWithStablePaging() = runBlocking {
        val accountA = SourceAccount("conn-a", "user")
        val accountB = SourceAccount("conn-b", "user")
        dao.replaceLibrary(listOf(book("conn-a", "user", "lib-a", "item-2", "The Zebra", null, null, emptyList())), sync("conn-a", "user", "lib-a"))
        dao.replaceLibrary(listOf(book("conn-a", "user", "lib-a", "item-1", "100% Complete", "Writer", null, emptyList())), sync("conn-a", "user", "lib-a"))
        dao.replaceLibrary(listOf(book("conn-b", "user", "lib-b", "item-1", "100% Complete", null, null, emptyList())), sync("conn-b", "user", "lib-b"))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-a", "user", "lib-a", "A Library", "Alpha", enabled = true, discoveredAtMs = 1))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-b", "user", "lib-b", "B Library", "Beta", enabled = false, discoveredAtMs = 1))

        val all = dao.observeCombined(
            filter = RemoteBrowseFilter.All,
            pattern = "%100\\%%",
            offset = 0,
            limit = 10,
        ).first()
        assertEquals(listOf("conn-a:item-1"), all.map { "${it.book.connectionId}:${it.book.itemId}" })
        assertEquals("Alpha", all.single().connectionName)
        assertEquals("A Library", all.single().libraryName)

        val library = dao.observeCombined(
            filter = RemoteBrowseFilter.Library(RemoteLibraryKey(accountA, "lib-a")),
            pattern = null,
            offset = 1,
            limit = 1,
        ).first()
        assertEquals(listOf("The Zebra"), library.map { it.book.title })
        assertTrue(
            dao.observeCombined(
                filter = RemoteBrowseFilter.Connection(accountB.connectionId),
                pattern = null,
                offset = 0,
                limit = 10,
            ).first().isEmpty(),
        )
    }

    @Test
    fun disablingLibraryRetainsRowsWhileHidingThemAndAccountCleanupIsIsolated() = runBlocking {
        dao.replaceLibrary(listOf(book("conn-a", "user", "lib", "item", "A", null, null, emptyList())), sync("conn-a", "user", "lib"))
        dao.replaceLibrary(listOf(book("conn-b", "user", "lib", "item", "B", null, null, emptyList())), sync("conn-b", "user", "lib"))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-a", "user", "lib", "Library A", "A", enabled = true, discoveredAtMs = 1))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-b", "user", "lib", "Library B", "B", enabled = true, discoveredAtMs = 1))

        libraryDao.setEnabled("conn-a", "user", "lib", false)

        assertEquals(listOf("A"), dao.observeLibrary("conn-a", "user", "lib").first().map { it.title })
        assertEquals(listOf("B"), dao.observeCombined(RemoteBrowseFilter.All, null, 0, 10).first().map { it.book.title })

        dao.deleteForAccount("conn-a")

        assertTrue(dao.observeLibrary("conn-a", "user", "lib").first().isEmpty())
        assertEquals(listOf("B"), dao.observeCombined(RemoteBrowseFilter.All, null, 0, 10).first().map { it.book.title })
    }

    private fun pattern(query: String): String = "%$query%"

    private fun sync(connectionId: String, userId: String, libraryId: String): SourceIndexSyncEntity =
        SourceIndexSyncEntity(connectionId, userId, libraryId, 1L)

    private fun book(
        connectionId: String,
        userId: String,
        libraryId: String,
        itemId: String,
        title: String,
        author: String?,
        seriesName: String?,
        tags: List<String>,
    ): SourceIndexBookEntity {
        val summary = com.omnitome.model.source.SourceBookSummary(
            ref = com.omnitome.model.source.SourceBookRef(
                com.omnitome.model.source.SourceAccount(connectionId, userId),
                libraryId,
                itemId,
            ),
            title = title,
            author = author,
            seriesName = seriesName,
            tags = tags,
        )
        return com.omnitome.data.local.SourceIndexMapper.toEntity(summary, indexedAtMs = 1L)
    }
}
