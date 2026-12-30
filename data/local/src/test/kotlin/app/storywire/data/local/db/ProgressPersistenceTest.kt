package app.storywire.data.local.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Exercises the DAO transaction body; SQLite locking/rollback still needs device coverage. */
class ProgressPersistenceTest {
    @Test fun deletedBookDoesNotReceiveCheckpoint() = runBlocking {
        val dao = RecordingDao()
        dao.saveProgressIfPresent(ProgressEntity("deleted", 123L, -1L, false, 1L, 2, 123L))
        assertNull(dao.saved)
    }

    @Test fun checkpointRetainsPartCoordinates() = runBlocking {
        val dao = RecordingDao().apply { exists = true }
        val checkpoint = ProgressEntity("book", 123L, -1L, false, 1L, 2, 123L)
        dao.saveProgressIfPresent(checkpoint)
        assertEquals(checkpoint, dao.saved)
    }

    private class RecordingDao : CatalogDao {
        var exists = false
        var saved: ProgressEntity? = null
        override suspend fun bookExists(bookId: String) = exists
        override suspend fun progressForBook(bookId: String) = saved
        override suspend fun upsertProgress(progress: ProgressEntity) { saved = progress }
        override fun listeningEvents(since: Long): Flow<List<ListeningEvent>> = flowOf(emptyList())
        override fun listeningStates(): Flow<List<ListeningState>> = flowOf(emptyList())
        override fun observeBooksWithRelations(): Flow<List<BookWithRelations>> = flowOf(emptyList())
        override suspend fun coverUri(bookId: String): String? = null
        override suspend fun bookWithRelations(bookId: String): BookWithRelations? = null
        override suspend fun upsertBook(book: BookEntity) = Unit
        override suspend fun upsertParts(parts: List<BookPartEntity>) = Unit
        override suspend fun upsertChapters(chapters: List<ChapterEntity>) = Unit
        override suspend fun deleteBook(bookId: String) { exists = false }
        override suspend fun touchLastPlayed(bookId: String, timestampMs: Long) = Unit
        override suspend fun contextRewindLastActiveAt(bookId: String): Long? = null
        override suspend fun upsertContextRewind(state: ContextRewindEntity) = Unit
        override suspend fun deleteAllBooks() { exists = false }
        override suspend fun booksForResources(uris: List<String>): List<String> = emptyList()
        override suspend fun booksForSource(connectionId: String): List<String> = emptyList()
        override fun observeImportedSourceIds(connectionId: String): Flow<List<String>> = flowOf(emptyList())
        override fun observeSourceBookIds(): Flow<List<String>> = flowOf(emptyList())
        override fun observeSourceBookIds(connectionId: String): Flow<List<String>> = flowOf(emptyList())
        override suspend fun deleteBooksForSource(connectionId: String) = Unit
        override suspend fun deleteBooksForSourceExcept(connectionId: String, preservedBookIds: List<String>) = Unit
        override suspend fun deletePartsForBook(bookId: String) = Unit
        override suspend fun deleteChaptersForBook(bookId: String) = Unit
    }
}
