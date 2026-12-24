package app.storywire.data.local

import app.storywire.data.local.db.SourceIndexBookEntity
import app.storywire.data.local.db.SourceIndexBookWithLibrary
import app.storywire.data.local.db.SourceIndexDao
import app.storywire.data.local.db.SourceIndexLibraryDao
import app.storywire.data.local.db.SourceIndexLibraryEntity
import app.storywire.data.local.db.SourceIndexSyncEntity
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CombinedSourceIndexRepositoryTest {
    @Test
    fun combinedBrowseMapsLabelsAndEscapesFilterQueryBeforePaging() = runBlocking {
        val account = SourceAccount("connection", "user")
        val dao = RecordingDao(SourceIndexMapper.toEntity(
            SourceBookSummary(SourceBookRef(account, "library", "item"), "100%_ Done", "Author"),
            indexedAtMs = 1,
        ))
        val repository = RemoteLibraryIndexRepository(dao, NoopLibraryDao())

        val rows = repository.observe(
            RemoteBrowseFilter.Library(RemoteLibraryKey(account, "library")),
            query = "100%_",
            offset = 2,
            limit = 5,
        ).first()

        assertEquals(listOf("100%_ Done"), rows.map { it.summary.title })
        assertEquals("My Server", rows.single().connectionName)
        assertEquals("My Library", rows.single().libraryName)
        assertEquals(listOf("library", "connection", "user", "library", "%100\\%\\_%", "2", "5"), dao.combinedArguments)
    }

    private class RecordingDao(private val entity: SourceIndexBookEntity) : SourceIndexDao {
        var combinedArguments: List<String?> = emptyList()

        override fun observeLibrary(connectionId: String, userId: String, libraryId: String): Flow<List<SourceIndexBookEntity>> = flowOf(emptyList())
        override fun search(connectionId: String, userId: String, libraryId: String, pattern: String): Flow<List<SourceIndexBookEntity>> = flowOf(emptyList())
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
        ): Flow<List<SourceIndexBookWithLibrary>> {
            combinedArguments = listOf(filterKind, connectionId, userId, libraryId, pattern, offset.toString(), limit.toString())
            return flowOf(listOf(SourceIndexBookWithLibrary(entity, "My Server", "My Library")))
        }
        override suspend fun lastSuccessAtMs(connectionId: String, userId: String, libraryId: String): Long? = null
        override suspend fun replaceLibrary(books: List<SourceIndexBookEntity>, sync: SourceIndexSyncEntity) = Unit
        override suspend fun deleteLibrary(connectionId: String, userId: String, libraryId: String) = Unit
        override suspend fun insertBooks(books: List<SourceIndexBookEntity>) = Unit
        override suspend fun upsertSync(sync: SourceIndexSyncEntity) = Unit
        override suspend fun deleteBooksForAccount(connectionId: String) = Unit
        override suspend fun deleteSyncForAccount(connectionId: String) = Unit
        override suspend fun deleteLibrariesForAccount(connectionId: String) = Unit
    }

    private class NoopLibraryDao : SourceIndexLibraryDao {
        override fun observeAll(): Flow<List<SourceIndexLibraryEntity>> = flowOf(emptyList())
        override fun observeHasLibraries(): Flow<Boolean> = flowOf(false)
        override suspend fun upsert(entity: SourceIndexLibraryEntity) = Unit
        override suspend fun setEnabled(connectionId: String, userId: String, libraryId: String, enabled: Boolean) = Unit
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
