package app.storywire.player.ui.remote

import app.storywire.player.di.RemoteConnectionAuthState
import app.storywire.player.di.RemoteConnectionState
import app.storywire.player.di.RemoteConnectionStatus
import app.storywire.data.local.IndexedSourceBook
import app.storywire.data.local.RemoteLibraryIndex
import app.storywire.data.remote.RemoteConnectionConfig
import app.storywire.model.Book
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceBookSummary
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteLibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun allFilterRetainsTwoServersWithIdenticalLibraryAndItemIds() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply {
            rows.value = listOf(
                indexed("one", "same"),
                indexed("two", "same"),
            )
        }
        val vm = viewModel(gateway, index)

        gateway.connections.value = state(status("one", "same"), status("two", "same"))
        advanceUntilIdle()

        assertEquals(RemoteBrowseFilter.All, vm.catalog.value.filter)
        assertEquals(2, vm.catalog.value.libraries.size)
        assertEquals(listOf("one", "two"), vm.catalog.value.books.map { it.ref.account.connectionId })
    }

    @Test
    fun libraryFilterAndTrimmedQueryArePassedToCombinedIndex() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex()
        val vm = viewModel(gateway, index)
        val selected = RemoteLibraryKey(SourceAccount("one", "user"), "library")
        gateway.connections.value = state(status("one", "library"))
        advanceUntilIdle()

        vm.selectLibrary(selected)
        vm.setSearchQuery("  dune  ")
        advanceTimeBy(251)
        advanceUntilIdle()

        assertEquals(RemoteBrowseFilter.Library(selected), index.lastFilter)
        assertEquals("dune", index.lastQuery)
    }

    @Test
    fun removedConnectionResetsItsInvalidLibraryFilterToAllButKeepsCachedRows() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { rows.value = listOf(indexed("one", "book")) }
        val vm = viewModel(gateway, index)
        val selected = RemoteLibraryKey(SourceAccount("one", "user"), "library")
        gateway.connections.value = state(status("one", "library"))
        advanceUntilIdle()
        vm.selectLibrary(selected)
        advanceUntilIdle()

        gateway.connections.value = RemoteConnectionState()
        advanceUntilIdle()

        assertEquals(RemoteBrowseFilter.All, vm.catalog.value.filter)
        assertEquals(listOf("book"), vm.catalog.value.books.map { it.title })
    }

    @Test
    fun openingCachedDetailsWorksOfflineAndAnUncachedTitleRequestsOnlyItsOwnMetadata() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex()
        val cached = indexed("one", "first").summary
        val id = app.storywire.model.source.SourceIdentity.bookId(cached.ref)
        val vm = RemoteLibraryViewModel(gateway, index, syncer(index), { MutableStateFlow(setOf(id)) })
        advanceUntilIdle()

        assertEquals(id, vm.openBook(cached).getOrThrow())
        assertTrue(gateway.prepared.isEmpty())
        val other = indexed("two", "first").summary
        assertTrue(vm.openBook(other).isFailure)
        assertEquals(listOf(other.ref), gateway.prepared)
    }

    @Test
    fun refreshOnlyTargetsTheCurrentConnectionFilter() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex()
        val vm = viewModel(gateway, index)
        gateway.connections.value = state(status("one", "library"), status("two", "library"))
        advanceUntilIdle()
        gateway.bookCalls.clear()

        vm.selectFilter(RemoteBrowseFilter.Connection("one"))
        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf("one"), gateway.bookCalls.map { it.account.connectionId }.distinct())
    }

    @Test
    fun loadNextPageAppendsTheNextCombinedIndexWindow() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply {
            pages[0] = (0 until RemoteLibraryViewModel.PAGE_SIZE).map { indexed("one", "book-$it") }
            pages[RemoteLibraryViewModel.PAGE_SIZE] = listOf(indexed("two", "next"))
        }
        val vm = viewModel(gateway, index)
        advanceUntilIdle()

        assertTrue(vm.catalog.value.hasMore)
        vm.loadNextPage()
        advanceUntilIdle()

        assertEquals(RemoteLibraryViewModel.PAGE_SIZE, index.lastOffset)
        assertEquals(RemoteLibraryViewModel.PAGE_SIZE + 1, vm.catalog.value.books.size)
        assertTrue(!vm.catalog.value.hasMore)
    }

    private fun viewModel(gateway: FakeGateway, index: FakeIndex): RemoteLibraryViewModel =
        RemoteLibraryViewModel(
            gateway,
            index,
            syncer(index, gateway),
            { MutableStateFlow(emptySet()) },
            RemoteLibrarySyncCoordinator(index, syncer(index, gateway), workerScope = CoroutineScope(dispatcher)),
        )

    private fun syncer(index: FakeIndex, gateway: FakeGateway = FakeGateway()) = RemoteLibraryIndexSyncer(
        index = index,
        fetchPage = gateway::books,
        now = { 1_000L },
    )

    private fun state(vararg statuses: RemoteConnectionStatus) = RemoteConnectionState(connections = statuses.toList())

    private fun status(connectionId: String, libraryId: String): RemoteConnectionStatus = RemoteConnectionStatus(
        config = RemoteConnectionConfig(
            connectionId = connectionId,
            provider = RemoteProvider.AUDIOBOOKSHELF,
            displayName = "Server $connectionId",
            address = "https://$connectionId.example.test",
            username = "user",
            userId = "user",
            credentialRef = "credential:$connectionId",
            enabledLibraryIds = setOf(libraryId),
        ),
        authState = RemoteConnectionAuthState.CONNECTED,
        discoveredLibraries = listOf(SourceLibrary(libraryId, "Library $connectionId")),
    )

    private fun indexed(connectionId: String, itemId: String): IndexedSourceBook {
        val account = SourceAccount(connectionId, "user")
        return IndexedSourceBook(summary(account, "library", itemId), "Server $connectionId", "Library")
    }

    private fun summary(account: SourceAccount, library: String, itemId: String) = SourceBookSummary(
        ref = SourceBookRef(account, library, itemId), title = itemId, author = null,
    )

    private class FakeGateway : RemoteCatalogGateway {
        override val connections = MutableStateFlow(RemoteConnectionState())
        val bookCalls = mutableListOf<SourceBookRef>()
        override suspend fun libraries(connectionId: String): Result<List<SourceLibrary>> = Result.success(emptyList())
        override suspend fun books(account: SourceAccount, libraryId: String, page: Int): Result<SourcePage> {
            bookCalls += SourceBookRef(account, libraryId, "request-$page")
            return Result.success(SourcePage(emptyList(), null))
        }
        override suspend fun cover(ref: SourceBookRef): Result<String?> = Result.success(null)
        val prepared = mutableListOf<SourceBookRef>()
        override suspend fun prepareBook(ref: SourceBookRef): Result<Book> {
            prepared += ref
            return Result.failure(java.io.IOException("offline"))
        }
        override suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean): Result<Unit> = Result.success(Unit)
    }

    private class FakeIndex : RemoteLibraryIndex {
        val rows = MutableStateFlow<List<IndexedSourceBook>>(emptyList())
        val pages = mutableMapOf<Int, List<IndexedSourceBook>>()
        var lastFilter: RemoteBrowseFilter? = null
        var lastQuery: String? = null
        var lastOffset: Int = 0
        override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> = MutableStateFlow(emptyList())
        override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> = MutableStateFlow(emptyList())
        override fun observe(filter: RemoteBrowseFilter, query: String, offset: Int, limit: Int): Flow<List<IndexedSourceBook>> {
            lastFilter = filter
            lastQuery = query
            lastOffset = offset
            return MutableStateFlow(pages[offset] ?: rows.value)
        }
        override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? = 1_000L
        override suspend fun replaceLibrary(account: SourceAccount, libraryId: String, books: List<SourceBookSummary>, syncedAtMs: Long) = Unit
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
