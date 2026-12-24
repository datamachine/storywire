package app.storywire.data.local

import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceLibrary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

data class IndexedSourceBook(
    val summary: SourceBookSummary,
    val connectionName: String,
    val libraryName: String,
)

data class IndexedRemoteLibrary(
    val key: RemoteLibraryKey,
    val name: String,
    val connectionName: String,
    val enabled: Boolean,
)

enum class RecentShelf(val label: String) {
    ADDED("Recently Added"),
    RELEASED("Recently Released"),
}

enum class DirectoryKind { AUTHOR, SERIES, GENRE }
data class LibraryGroup(val name: String, val bookCount: Int)

const val UNKNOWN_GENRE = "Uncategorized"

data class DeviceTitle(
    val id: String,
    val title: String,
    val author: String?,
    val seriesName: String?,
    val seriesPosition: Double?,
    val coverUri: String?,
)

interface RemoteLibraryIndex {
    fun deviceTitles(): Flow<List<DeviceTitle>> = flowOf(emptyList())
    fun recent(filter: RemoteBrowseFilter, shelf: RecentShelf, limit: Int): Flow<List<IndexedSourceBook>> =
        flowOf(emptyList())
    fun groups(filter: RemoteBrowseFilter, kind: DirectoryKind): Flow<List<LibraryGroup>> = flowOf(emptyList())
    fun groupBooks(filter: RemoteBrowseFilter, kind: DirectoryKind, name: String): Flow<List<IndexedSourceBook>> =
        flowOf(emptyList())

    fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>>
    fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>>
    fun observe(
        filter: RemoteBrowseFilter,
        query: String,
        offset: Int,
        limit: Int,
    ): Flow<List<IndexedSourceBook>> = flowOf(emptyList())
    /** Emits whether any discovered library metadata remains cached, including disabled sources. */
    fun observeHasCachedLibraries(): Flow<Boolean> = flowOf(false)
    /** Emits cached library labels so unavailable sources remain filterable offline. */
    fun observeCachedLibraries(): Flow<List<IndexedRemoteLibrary>> = flowOf(emptyList())
    suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long?
    suspend fun replaceLibrary(
        account: SourceAccount,
        libraryId: String,
        books: List<SourceBookSummary>,
        syncedAtMs: Long,
    )
    suspend fun replaceLibraryMetadata(
        account: SourceAccount,
        library: SourceLibrary,
        connectionName: String,
        enabled: Boolean,
        discoveredAtMs: Long = System.currentTimeMillis(),
    ) = Unit
    suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean) = Unit
    suspend fun deleteForAccount(connectionId: String)
}
