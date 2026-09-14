package com.omnitome.app.ui.remote

import com.omnitome.app.di.RemoteConnectionAuthState
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.RemoteConnectionStatus
import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.data.remote.RemoteConnectionConfig
import com.omnitome.model.Book
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.RemoteProvider
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceIdentity
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteLibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun neverSyncedLibraryStartsSync() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = null }
        val vm = viewModel(gateway, index)

        gateway.connections.value = connected()

        advanceUntilIdle()
        assertEquals(1, index.replaceCalls)
        assertFalse(vm.catalog.value.neverSynced)
        assertFalse(vm.catalog.value.isSyncing)
    }

    @Test
    fun freshIndexDoesNotSyncOnEntry() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connections.value = connected()

        advanceUntilIdle()
        assertEquals(0, index.replaceCalls)
        assertFalse(vm.catalog.value.isStale)
    }

    @Test
    fun staleIndexSyncsOnEntry() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 0L }
        val vm = viewModel(gateway, index, now = RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS + 1)

        gateway.connections.value = connected()

        advanceUntilIdle()
        assertEquals(1, index.replaceCalls)
    }

    @Test
    fun manualRefreshSyncsEvenWhenFresh() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connections.value = connected()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        assertEquals(1, index.replaceCalls)
    }

    @Test
    fun searchPropagatesToIndexAndPublishesRows() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply {
            lastSuccess = 1_000L
            searchRows.value = listOf(summary("dune"))
        }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connections.value = connected()
        advanceUntilIdle()
        vm.setSearchQuery("dune")
        advanceUntilIdle()

        assertTrue(index.searchCalls >= 1)
        assertEquals(listOf("dune"), vm.catalog.value.books.map { it.title })
    }

    @Test
    fun selectingLibraryClearsSearchQuery() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connections.value = connected()
        advanceUntilIdle()
        vm.setSearchQuery("dune")
        vm.selectLibrary("lib")
        advanceUntilIdle()

        assertEquals("", vm.catalog.value.searchQuery)
    }

    @Test
    fun disconnectClearsIndexState() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connections.value = connected()
        advanceUntilIdle()
        gateway.connections.value = RemoteConnectionState(errorMessage = "Remote session expired; reconnect required")
        advanceUntilIdle()

        assertEquals(null, vm.catalog.value.selectedLibraryId)
        assertTrue(vm.catalog.value.books.isEmpty())
    }

    @Test
    fun importedIdsAreExposed() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = RemoteLibraryViewModel(
            gateway = gateway,
            index = index,
            syncer = syncer(index),
            observeImportedIds = { MutableStateFlow(setOf("source:x")) },
        )

        gateway.connections.value = connected()
        advanceUntilIdle()

        assertEquals(setOf("source:x"), vm.catalog.value.importedIds)
    }

    @Test
    fun failedImportKeepsErrorOnTheBookCard() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)
        val book = summary("dune")

        gateway.connections.value = connected()
        advanceUntilIdle()
        vm.importBook(book)
        advanceUntilIdle()

        val id = SourceIdentity.bookId(book.ref)
        assertEquals("Audiobookshelf request failed. Try again.", vm.catalog.value.importErrors[id])
        assertEquals(null, vm.catalog.value.errorMessage)
    }

    @Test
    fun loadingRemoteCoverStoresItForTheBookCard() = runTest(dispatcher) {
        val gateway = FakeGateway().apply {
            coverResult = Result.success("content://covers/dune")
        }
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)
        val book = summary("dune")

        gateway.connections.value = connected()
        advanceUntilIdle()
        vm.loadCover(book)
        advanceUntilIdle()

        assertEquals("content://covers/dune", vm.catalog.value.coverUris[SourceIdentity.bookId(book.ref)])
    }

    @Test
    fun manualRefreshReloadsLibrariesWhenNoneSelected() = runTest(dispatcher) {
        val gateway = FakeGateway(failLibraries = true)
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connections.value = connected()
        advanceUntilIdle()
        val callsBefore = gateway.librariesCalls
        vm.refresh()
        advanceUntilIdle()

        assertTrue(gateway.librariesCalls > callsBefore)
    }

    private fun viewModel(
        gateway: FakeGateway,
        index: FakeIndex,
        now: Long = 1_000L,
    ): RemoteLibraryViewModel = RemoteLibraryViewModel(
        gateway = gateway,
        index = index,
        syncer = syncer(index, now),
        observeImportedIds = { MutableStateFlow(emptySet()) },
    )

    private fun syncer(index: FakeIndex, now: Long = 1_000L): RemoteLibraryIndexSyncer =
        RemoteLibraryIndexSyncer(index, { _, _ -> Result.success(SourcePage(emptyList(), null)) }, now = { now })

    private fun summary(title: String): SourceBookSummary = SourceBookSummary(
        ref = SourceBookRef(SourceAccount("conn", "user"), "lib", title),
        title = title,
        author = null,
    )

    private fun connected(): RemoteConnectionState = RemoteConnectionState(
        connections = listOf(RemoteConnectionStatus(RemoteConnectionConfig(
            connectionId = "conn",
            provider = RemoteProvider.AUDIOBOOKSHELF,
            displayName = "user",
            address = "https://audiobooks.example.test",
            username = "user",
            userId = "user",
            credentialRef = "credential:conn",
            enabledLibraryIds = setOf("lib"),
        ), RemoteConnectionAuthState.CONNECTED)),
    )

    private class FakeGateway(private val failLibraries: Boolean = false) : RemoteCatalogGateway {
        override val connections = MutableStateFlow(RemoteConnectionState())
        var librariesCalls = 0
        var coverResult: Result<String?> = Result.success(null)
        override suspend fun libraries(connectionId: String): Result<List<SourceLibrary>> {
            librariesCalls++
            return if (failLibraries) Result.failure(IllegalStateException("boom"))
            else Result.success(listOf(SourceLibrary("lib", "Library")))
        }
        override suspend fun books(account: SourceAccount, libraryId: String, page: Int): Result<SourcePage> =
            Result.success(SourcePage(emptyList(), null))
        override suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean): Result<Unit> = Result.success(Unit)
        override suspend fun importBook(ref: SourceBookRef): Result<Book> =
            Result.failure(IllegalStateException("unused"))
        override suspend fun cover(ref: SourceBookRef): Result<String?> = coverResult
    }

    private class FakeIndex : RemoteLibraryIndex {
        val libraryRows = MutableStateFlow<List<SourceBookSummary>>(emptyList())
        val searchRows = MutableStateFlow<List<SourceBookSummary>>(emptyList())
        var lastSuccess: Long? = null
        var replaceCalls = 0
        var searchCalls = 0

        override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> = libraryRows
        override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> {
            searchCalls++
            return searchRows
        }
        override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? = lastSuccess
        override suspend fun replaceLibrary(
            account: SourceAccount,
            libraryId: String,
            books: List<SourceBookSummary>,
            syncedAtMs: Long,
        ) {
            replaceCalls++
            lastSuccess = syncedAtMs
        }
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
