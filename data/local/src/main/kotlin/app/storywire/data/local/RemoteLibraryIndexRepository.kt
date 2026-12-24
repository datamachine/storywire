package app.storywire.data.local

import app.storywire.data.local.db.IndexSearchText
import app.storywire.data.local.db.SourceIndexDao
import app.storywire.data.local.db.SourceIndexLibraryDao
import app.storywire.data.local.db.SourceIndexLibraryEntity
import app.storywire.data.local.db.SourceIndexSyncEntity
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceLibrary
import kotlinx.coroutines.flow.Flow
import app.storywire.data.local.db.IndexTagsCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class RemoteLibraryIndexRepository(
    private val dao: SourceIndexDao,
    private val libraryDao: SourceIndexLibraryDao,
) : RemoteLibraryIndex {
    private fun <T> scoped(
        filter: RemoteBrowseFilter,
        query: (String, String?, String?, String?) -> T,
    ): T = when (filter) {
        RemoteBrowseFilter.All -> query("all", null, null, null)
        is RemoteBrowseFilter.Connection -> query("connection", filter.connectionId, null, null)
        is RemoteBrowseFilter.Library -> with(filter.key) {
            query("library", account.connectionId, account.userId, libraryId)
        }
    }

    override fun deviceTitles() = dao.deviceTitles()

    override fun recent(filter: RemoteBrowseFilter, shelf: RecentShelf, limit: Int) =
        scoped(filter) { scope, id, user, library ->
            require(limit > 0)
            dao.recent(scope, id, user, library, shelf == RecentShelf.RELEASED, limit).map { rows ->
                rows.map { IndexedSourceBook(SourceIndexMapper.toDomain(it.book), it.connectionName, it.libraryName) }
            }
        }

    override fun groups(filter: RemoteBrowseFilter, kind: DirectoryKind) = scoped(filter) { scope, id, user, library ->
        if (kind == DirectoryKind.GENRE) {
            dao.genres(scope, id, user, library, UNKNOWN_GENRE).map { rows ->
                val counts = sortedMapOf<String, Int>(String.CASE_INSENSITIVE_ORDER)
                rows.forEach { row ->
                    IndexTagsCodec.decode(row).forEach { counts[it] = (counts[it] ?: 0) + 1 }
                }
                counts.map { LibraryGroup(it.key, it.value) }
            }.flowOn(Dispatchers.Default)
        } else dao.groups(scope, id, user, library, kind == DirectoryKind.SERIES)
    }

    override fun groupBooks(filter: RemoteBrowseFilter, kind: DirectoryKind, name: String) =
        scoped(filter) { scope, id, user, library ->
            dao.groupBooks(
                scope, id, user, library, kind == DirectoryKind.SERIES, name,
                UNKNOWN_GENRE.takeIf { kind == DirectoryKind.GENRE },
            ).map { rows ->
                rows.map { IndexedSourceBook(SourceIndexMapper.toDomain(it.book), it.connectionName, it.libraryName) }
            }
        }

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
