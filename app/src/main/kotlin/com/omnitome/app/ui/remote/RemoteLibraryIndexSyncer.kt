package com.omnitome.app.ui.remote

import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class IndexSyncOutcome(val bookCount: Int, val syncedAtMs: Long)

class RemoteLibraryIndexSyncer(
    private val index: RemoteLibraryIndex,
    private val fetchPage: suspend (account: SourceAccount, libraryId: String, page: Int) -> Result<SourcePage>,
    private val now: () -> Long = System::currentTimeMillis,
    private val staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
    private val maxPages: Int = DEFAULT_MAX_PAGES,
) {
    constructor(
        index: RemoteLibraryIndex,
        fetchPage: suspend (libraryId: String, page: Int) -> Result<SourcePage>,
        now: () -> Long = System::currentTimeMillis,
        staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
        maxPages: Int = DEFAULT_MAX_PAGES,
    ) : this(index, { _, libraryId, page -> fetchPage(libraryId, page) }, now, staleAfterMs, maxPages)
    fun isStale(lastSuccessAtMs: Long?): Boolean =
        lastSuccessAtMs == null || now() - lastSuccessAtMs > staleAfterMs

    suspend fun sync(account: SourceAccount, libraryId: String): Result<IndexSyncOutcome> {
        val accumulated = mutableListOf<SourceBookSummary>()
        var page = 0
        while (true) {
            if (page >= maxPages) {
                return Result.failure(IllegalStateException("Remote library index exceeded $maxPages pages"))
            }
            currentCoroutineContext().ensureActive()
            val sourcePage = fetchPage(account, libraryId, page).getOrElse { return Result.failure(it) }
            accumulated += sourcePage.items
            page = sourcePage.nextPage ?: break
        }
        val syncedAtMs = now()
        index.replaceLibrary(account, libraryId, accumulated, syncedAtMs)
        return Result.success(IndexSyncOutcome(accumulated.size, syncedAtMs))
    }

    companion object {
        const val DEFAULT_STALE_AFTER_MS = 24 * 60 * 60 * 1000L
        const val DEFAULT_MAX_PAGES = 1_000
    }
}
