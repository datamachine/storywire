package app.storywire.player.ui.remote

import app.storywire.data.local.RemoteLibraryIndex
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourcePage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class IndexSyncOutcome(val bookCount: Int, val syncedAtMs: Long)

/** A lifecycle change invalidated a completed fetch before it could replace cached rows. */
internal class IndexPublicationInvalidatedException : IllegalStateException()

class RemoteLibraryIndexSyncer(
    private val index: RemoteLibraryIndex,
    private val fetchPage: suspend (account: SourceAccount, libraryId: String, page: Int) -> Result<SourcePage>,
    private val now: () -> Long = System::currentTimeMillis,
    private val staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
    private val maxPages: Int = DEFAULT_MAX_PAGES,
) {
    fun isStale(lastSuccessAtMs: Long?): Boolean =
        lastSuccessAtMs == null || now() - lastSuccessAtMs > staleAfterMs

    suspend fun sync(
        account: SourceAccount,
        libraryId: String,
        canPublish: suspend () -> Boolean = { true },
        publish: suspend (List<SourceBookSummary>, Long) -> Boolean = { books, syncedAtMs ->
            index.replaceLibrary(account, libraryId, books, syncedAtMs)
            true
        },
    ): Result<IndexSyncOutcome> {
        val accumulated = mutableListOf<SourceBookSummary>()
        var page = 0
        val seenPages = mutableSetOf<Int>()
        while (true) {
            if (page >= maxPages) {
                return Result.failure(IllegalStateException("Remote library index exceeded $maxPages pages"))
            }
            if (!seenPages.add(page)) {
                return Result.failure(IllegalStateException("Remote library index repeated page $page"))
            }
            currentCoroutineContext().ensureActive()
            val sourcePage = fetchPage(account, libraryId, page).getOrElse { return Result.failure(it) }
            accumulated += sourcePage.items
            val next = sourcePage.nextPage ?: break
            if (next < 0) return Result.failure(IllegalStateException("Remote library index returned invalid page $next"))
            page = next
        }
        currentCoroutineContext().ensureActive()
        if (!canPublish()) return Result.failure(IndexPublicationInvalidatedException())
        val syncedAtMs = now()
        if (!publish(accumulated, syncedAtMs)) return Result.failure(IndexPublicationInvalidatedException())
        return Result.success(IndexSyncOutcome(accumulated.size, syncedAtMs))
    }

    companion object {
        const val DEFAULT_STALE_AFTER_MS = 24 * 60 * 60 * 1000L
        const val DEFAULT_MAX_PAGES = 1_000
    }
}
