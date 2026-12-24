package app.storywire.data.local

import app.storywire.data.local.db.SourceIndexBookEntity
import app.storywire.data.local.db.SourceIndexDao
import app.storywire.data.local.db.SourceIndexBookWithLibrary
import app.storywire.data.local.db.SourceIndexLibraryDao
import app.storywire.data.local.db.SourceIndexLibraryEntity
import app.storywire.data.local.db.SourceIndexSyncEntity
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteLibraryIndexRepositoryTest {
    private val account = SourceAccount("conn", "user")
    private val summary = SourceBookSummary(
        ref = SourceBookRef(account, "lib", "item"),
        title = "Dune",
        author = "Frank Herbert",
    )

    @Test
    fun replaceMapsSummariesAndWritesSyncMarker() = runBlocking {
        val dao = RecordingDao()
        val repository = RemoteLibraryIndexRepository(dao, RecordingLibraryDao())

        repository.replaceLibrary(account, "lib", listOf(summary), syncedAtMs = 99L)

        assertEquals(1, dao.replaced?.first?.size)
        assertEquals("dune\u001ffrank herbert", dao.replaced?.first?.single()?.searchText)
        assertEquals(SourceIndexSyncEntity("conn", "user", "lib", 99L), dao.replaced?.second)
    }

    @Test
    fun searchDelegatesWithEscapedPattern() {
        val dao = RecordingDao()
        val repository = RemoteLibraryIndexRepository(dao, RecordingLibraryDao())

        repository.search(account, "lib", "100%_done")

        assertEquals("%100\\%\\_done%", dao.lastPattern)
    }

    private class RecordingDao : SourceIndexDao {
        var replaced: Pair<List<SourceIndexBookEntity>, SourceIndexSyncEntity>? = null
        var lastPattern: String? = null

        override fun observeLibrary(connectionId: String, userId: String, libraryId: String): Flow<List<SourceIndexBookEntity>> =
            flowOf(emptyList())

        override fun search(
            connectionId: String,
            userId: String,
            libraryId: String,
            pattern: String,
        ): Flow<List<SourceIndexBookEntity>> {
            lastPattern = pattern
            return flowOf(emptyList())
        }

        override fun recent(
            filterKind: String, connectionId: String?, userId: String?, libraryId: String?,
            released: Boolean, limit: Int,
        ): Flow<List<SourceIndexBookWithLibrary>> = flowOf(emptyList())

        override fun deviceTitles(): Flow<List<DeviceTitle>> = flowOf(emptyList())

        override fun genres(
            filterKind: String, connectionId: String?, userId: String?, libraryId: String?, fallback: String,
        ): Flow<List<String>> = flowOf(emptyList())

        override fun groups(
            filterKind: String, connectionId: String?, userId: String?, libraryId: String?, series: Boolean,
        ): Flow<List<LibraryGroup>> = flowOf(emptyList())

        override fun groupBooks(
            filterKind: String, connectionId: String?, userId: String?, libraryId: String?,
            series: Boolean, groupName: String, genreFallback: String?,
        ): Flow<List<SourceIndexBookWithLibrary>> = flowOf(emptyList())

        override fun observeCombinedRaw(
            filterKind: String,
            connectionId: String?,
            userId: String?,
            libraryId: String?,
            pattern: String?,
            offset: Int,
            limit: Int,
        ): Flow<List<SourceIndexBookWithLibrary>> = flowOf(emptyList())

        override suspend fun lastSuccessAtMs(connectionId: String, userId: String, libraryId: String): Long? = null

        override suspend fun replaceLibrary(books: List<SourceIndexBookEntity>, sync: SourceIndexSyncEntity) {
            replaced = books to sync
        }

        override suspend fun deleteLibrary(connectionId: String, userId: String, libraryId: String) = Unit

        override suspend fun insertBooks(books: List<SourceIndexBookEntity>) = Unit

        override suspend fun upsertSync(sync: SourceIndexSyncEntity) = Unit

        override suspend fun deleteBooksForAccount(connectionId: String) = Unit

        override suspend fun deleteSyncForAccount(connectionId: String) = Unit

        override suspend fun deleteLibrariesForAccount(connectionId: String) = Unit
    }

    private class RecordingLibraryDao : SourceIndexLibraryDao {
        override fun observeAll(): Flow<List<SourceIndexLibraryEntity>> = flowOf(emptyList())
        override fun observeHasLibraries(): Flow<Boolean> = flowOf(false)
        override suspend fun upsert(entity: SourceIndexLibraryEntity) = Unit
        override suspend fun setEnabled(connectionId: String, userId: String, libraryId: String, enabled: Boolean) = Unit
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
