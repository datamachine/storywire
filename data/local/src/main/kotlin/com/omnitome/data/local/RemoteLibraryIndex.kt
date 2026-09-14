package com.omnitome.data.local

import com.omnitome.model.source.RemoteBrowseFilter
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceLibrary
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

interface RemoteLibraryIndex {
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
