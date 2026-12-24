package app.storywire.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogImportedIdsTest {
    private lateinit var db: StorywireDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, StorywireDatabase::class.java).build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun returnsOnlyTheRequestedConnectionsSourceBooks() = runBlocking {
        val dao = db.catalogDao()
        dao.upsertBook(book("a", "conn"))
        dao.upsertBook(book("b", "other"))
        dao.upsertBook(book("c", null))

        assertEquals(listOf("a"), dao.observeImportedSourceIds("conn").first())
    }

    @Test
    fun sourceBookFlowsAreDerivedFromCatalogRowsForAllAndOneConnection() = runBlocking {
        val dao = db.catalogDao()
        dao.upsertBook(book("a", "conn"))
        dao.upsertBook(book("b", "other"))
        dao.upsertBook(book("c", null))

        assertEquals(setOf("a", "b"), dao.observeSourceBookIds().first().toSet())
        assertEquals(setOf("a"), dao.observeSourceBookIds("conn").first().toSet())
    }

    private fun book(id: String, connectionId: String?) = BookEntity(
        id = id,
        title = id,
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        coverUri = null,
        totalDurationMs = 1,
        addedAtMs = 1,
        lastPlayedAtMs = null,
        sourceConnectionId = connectionId,
    )
}
