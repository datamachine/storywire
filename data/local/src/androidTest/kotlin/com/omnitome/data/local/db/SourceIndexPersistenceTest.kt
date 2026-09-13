package com.omnitome.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OmnitomeDatabase::class.java).build()
        dao = db.sourceIndexDao()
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
