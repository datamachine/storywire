package app.storywire.data.local.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.data.local.RoomProgressSyncRepository
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgressSyncPersistenceTest {
    private lateinit var database: StorywireDatabase
    private lateinit var repository: RoomProgressSyncRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            StorywireDatabase::class.java,
        ).setQueryExecutor(Executors.newSingleThreadExecutor()).build()
        repository = RoomProgressSyncRepository(database)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun recordSyncedKeepsPendingPushWhenNewerLocalWriteBumpedTimestamp() = runBlocking {
        database.catalogDao().upsertBook(book("book"))
        repository.markPendingPush("book", "connection", 100L)

        repository.recordSynced("book", "connection", 1_000L, false, 200L, pushedLocalUpdatedAtMs = 100L)
        val first = checkNotNull(repository.state("book"))
        assertFalse(first.pendingPush)
        assertNull(first.pendingLocalUpdatedAtMs)
        assertEquals(1_000L, first.baseline?.positionMs)

        repository.markPendingPush("book", "connection", 300L)
        repository.recordSynced("book", "connection", 2_000L, false, 400L, pushedLocalUpdatedAtMs = 250L)
        val second = checkNotNull(repository.state("book"))

        assertTrue(second.pendingPush)
        assertEquals(300L, second.pendingLocalUpdatedAtMs)
    }

    @Test
    fun deletingBookCascadesProgressSyncRow() = runBlocking {
        database.catalogDao().upsertBook(book("book"))
        repository.markPendingPush("book", "connection", 100L)
        assertTrue(checkNotNull(repository.state("book")).pendingPush)

        database.catalogDao().deleteBook("book")

        assertNull(repository.state("book"))
    }

    @Test
    fun cancelForAccountClearsPendingAndConflictWithoutTouchingLocalProgress() = runBlocking {
        database.catalogDao().upsertBook(book("book"))
        database.catalogDao().upsertProgress(
            ProgressEntity("book", 5_000L, 10_000L, isComplete = false, updatedAtMs = 10L),
        )
        repository.markPendingPush("book", "connection", 10L)
        repository.recordConflict("book", "connection", remotePositionMs = 7_000L, remoteIsComplete = false, remoteUpdatedAtMs = 20L)

        repository.cancelForAccount("connection")

        val state = checkNotNull(repository.state("book"))
        assertFalse(state.pendingPush)
        assertNull(state.conflict)
        assertEquals(5_000L, database.catalogDao().bookWithRelations("book")?.progress?.single()?.positionMs)
    }

    @Test
    fun serverPullPreservesListeningOrderAndRejectsAStalePosition() = runBlocking {
        val catalog = database.catalogDao()
        catalog.upsertBook(book("book").copy(lastPlayedAtMs = 42L))
        val initial = ProgressEntity("book", 4_000L, 10_000L, isComplete = false, updatedAtMs = 50L)
        assertTrue(catalog.applyServerProgress(null, initial))
        val seek = initial.copy(positionMs = 6_000L, updatedAtMs = 60L)
        catalog.upsertProgress(seek)
        assertFalse(catalog.applyServerProgress(initial, initial.copy(positionMs = 8_000L)))
        val row = checkNotNull(catalog.bookWithRelations("book"))
        assertEquals(seek, row.progress.single())
        assertEquals(42L, row.book.lastPlayedAtMs)
    }

    private fun book(id: String) = BookEntity(
        id = id,
        title = id,
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        coverUri = null,
        totalDurationMs = 10_000L,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
    )
}
