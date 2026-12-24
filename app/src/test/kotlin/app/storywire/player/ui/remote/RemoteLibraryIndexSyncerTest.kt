package app.storywire.player.ui.remote

import app.storywire.data.local.RemoteLibraryIndex
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourcePage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteLibraryIndexSyncerTest {
    private val account = SourceAccount("conn", "user")

    @Test
    fun fetchesEveryPageAndReplacesOnce() = runTest {
        val index = FakeIndex()
        val pages = mapOf(
            0 to Result.success(SourcePage(listOf(summary("a"), summary("b")), nextPage = 1)),
            1 to Result.success(SourcePage(listOf(summary("c")), nextPage = null)),
        )
        val syncer = RemoteLibraryIndexSyncer(index, { _, _, page -> pages.getValue(page) }, now = { 500L })

        val result = syncer.sync(account, "lib")

        assertEquals(IndexSyncOutcome(bookCount = 3, syncedAtMs = 500L), result.getOrThrow())
        assertEquals(1, index.replaceCalls)
        assertEquals(3, index.replaced.single().size)
    }

    @Test
    fun pageFailureKeepsExistingIndex() = runTest {
        val index = FakeIndex()
        val syncer = RemoteLibraryIndexSyncer(
            index,
            { _, _, page -> if (page == 0) Result.success(SourcePage(listOf(summary("a")), nextPage = 1)) else Result.failure(IllegalStateException("boom")) },
            now = { 500L },
        )

        val result = syncer.sync(account, "lib")

        assertTrue(result.isFailure)
        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun excessivePagesAbortWithoutWriting() = runTest {
        val index = FakeIndex()
        val syncer = RemoteLibraryIndexSyncer(
            index,
            { _, _, page -> Result.success(SourcePage(listOf(summary("a")), nextPage = page + 1)) },
            maxPages = 3,
        )

        val result = syncer.sync(account, "lib")

        assertTrue(result.isFailure)
        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun repeatedCursorAbortsWithoutReplacingTheLastGoodIndex() = runTest {
        val index = FakeIndex()
        val syncer = RemoteLibraryIndexSyncer(
            index,
            { requestedAccount, _, page ->
                assertEquals(account, requestedAccount)
                Result.success(SourcePage(listOf(summary("$page")), nextPage = 0))
            },
        )

        val result = syncer.sync(account, "lib")

        assertTrue(result.isFailure)
        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun cancelledSyncWritesNothing() = runTest {
        val index = FakeIndex()
        val gate = CompletableDeferred<Result<SourcePage>>()
        val syncer = RemoteLibraryIndexSyncer(index, { _, _, _ -> gate.await() })
        val job = launch { syncer.sync(account, "lib") }

        job.cancel()
        job.join()

        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun stalenessUsesTheTwentyFourHourThreshold() {
        val now = 1_000_000_000_000L
        val syncer = RemoteLibraryIndexSyncer(FakeIndex(), { _, _, _ -> Result.success(SourcePage(emptyList(), null)) }, now = { now })

        assertTrue(syncer.isStale(null))
        assertFalse(syncer.isStale(now - RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS + 1))
        assertTrue(syncer.isStale(now - RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS - 1))
    }

    private fun summary(itemId: String): SourceBookSummary = SourceBookSummary(
        ref = SourceBookRef(account, "lib", itemId),
        title = itemId,
        author = null,
    )

    private class FakeIndex : RemoteLibraryIndex {
        var replaceCalls = 0
        var replaced: List<List<SourceBookSummary>> = emptyList()
        private val rows = MutableStateFlow<List<SourceBookSummary>>(emptyList())

        override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> = rows
        override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> = rows
        override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? = null
        override suspend fun replaceLibrary(
            account: SourceAccount,
            libraryId: String,
            books: List<SourceBookSummary>,
            syncedAtMs: Long,
        ) {
            replaceCalls++
            replaced = replaced + listOf(books)
        }
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
