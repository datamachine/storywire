package com.omnitome.data.local

import com.omnitome.data.local.db.IndexSearchText
import com.omnitome.data.local.db.SourceIndexDao
import com.omnitome.data.local.db.SourceIndexSyncEntity
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RemoteLibraryIndexRepository(private val dao: SourceIndexDao) : RemoteLibraryIndex {
    override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> =
        dao.observeLibrary(account.connectionId, account.userId, libraryId)
            .map { rows -> rows.map(SourceIndexMapper::toDomain) }

    override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> =
        dao.search(account.connectionId, account.userId, libraryId, IndexSearchText.likePattern(query))
            .map { rows -> rows.map(SourceIndexMapper::toDomain) }

    override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? =
        dao.lastSuccessAtMs(account.connectionId, account.userId, libraryId)

    override suspend fun replaceLibrary(
        account: SourceAccount,
        libraryId: String,
        books: List<SourceBookSummary>,
        syncedAtMs: Long,
    ) {
        dao.replaceLibrary(
            books.map { SourceIndexMapper.toEntity(it, syncedAtMs) },
            SourceIndexSyncEntity(account.connectionId, account.userId, libraryId, syncedAtMs),
        )
    }

    override suspend fun deleteForAccount(connectionId: String) {
        dao.deleteForAccount(connectionId)
    }
}
