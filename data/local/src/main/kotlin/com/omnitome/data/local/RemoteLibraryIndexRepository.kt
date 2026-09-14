package com.omnitome.data.local

import com.omnitome.data.local.db.IndexSearchText
import com.omnitome.data.local.db.SourceIndexDao
import com.omnitome.data.local.db.SourceIndexLibraryDao
import com.omnitome.data.local.db.SourceIndexLibraryEntity
import com.omnitome.data.local.db.SourceIndexSyncEntity
import com.omnitome.model.source.RemoteBrowseFilter
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceLibrary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RemoteLibraryIndexRepository(
    private val dao: SourceIndexDao,
    private val libraryDao: SourceIndexLibraryDao,
) : RemoteLibraryIndex {
    override fun observeHasCachedLibraries(): Flow<Boolean> = libraryDao.observeHasLibraries()

    override fun observeCachedLibraries(): Flow<List<IndexedRemoteLibrary>> = libraryDao.observeAll().map { rows ->
        rows.map { row ->
            IndexedRemoteLibrary(
                key = RemoteLibraryKey(SourceAccount(row.connectionId, row.userId), row.libraryId),
                name = row.name,
                connectionName = row.connectionName,
                enabled = row.enabled,
            )
        }
    }

    override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> =
        dao.observeLibrary(account.connectionId, account.userId, libraryId)
            .map { rows -> rows.map(SourceIndexMapper::toDomain) }

    override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> =
        dao.search(account.connectionId, account.userId, libraryId, IndexSearchText.likePattern(query))
            .map { rows -> rows.map(SourceIndexMapper::toDomain) }

    override fun observe(
        filter: RemoteBrowseFilter,
        query: String,
        offset: Int,
        limit: Int,
    ): Flow<List<IndexedSourceBook>> {
        require(offset >= 0) { "Offset must not be negative" }
        require(limit > 0) { "Limit must be positive" }
        val pattern = query.takeIf(String::isNotBlank)?.let(IndexSearchText::likePattern)
        return dao.observeCombined(filter, pattern, offset, limit).map { rows ->
            rows.map { row ->
                IndexedSourceBook(SourceIndexMapper.toDomain(row.book), row.connectionName, row.libraryName)
            }
        }
    }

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

    override suspend fun replaceLibraryMetadata(
        account: SourceAccount,
        library: SourceLibrary,
        connectionName: String,
        enabled: Boolean,
        discoveredAtMs: Long,
    ) {
        libraryDao.upsert(
            SourceIndexLibraryEntity(
                connectionId = account.connectionId,
                userId = account.userId,
                libraryId = library.id,
                name = library.name,
                connectionName = connectionName,
                enabled = enabled,
                discoveredAtMs = discoveredAtMs,
            ),
        )
    }

    override suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean) {
        libraryDao.setEnabled(key.account.connectionId, key.account.userId, key.libraryId, enabled)
    }

    override suspend fun deleteForAccount(connectionId: String) {
        dao.deleteForAccount(connectionId)
    }
}
