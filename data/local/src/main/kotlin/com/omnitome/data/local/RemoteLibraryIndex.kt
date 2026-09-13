package com.omnitome.data.local

import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow

interface RemoteLibraryIndex {
    fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>>
    fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>>
    suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long?
    suspend fun replaceLibrary(
        account: SourceAccount,
        libraryId: String,
        books: List<SourceBookSummary>,
        syncedAtMs: Long,
    )
    suspend fun deleteForAccount(connectionId: String)
}
