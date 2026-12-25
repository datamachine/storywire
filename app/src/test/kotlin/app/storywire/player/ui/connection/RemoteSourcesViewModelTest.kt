package app.storywire.player.ui.connection

import app.storywire.player.di.initialPlexLibrary
import app.storywire.model.source.SourceLibrary
import app.storywire.player.di.RemoteConnectionAuthState
import app.storywire.player.di.RemoteConnectionState
import app.storywire.player.di.RemoteConnectionStatus
import app.storywire.data.remote.RemoteConnectionConfig
import app.storywire.model.source.RemoteProvider
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSourcesViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun rowsShowProviderLabelEnabledCountAndStatus() = runTest {
        val gateway = FakeGateway(connectedState())
        val vm = RemoteSourcesViewModel(gateway, FakePlexAuthorizationLauncher())
        advanceUntilIdle()

        val row = vm.state.value.rows.single()
        assertEquals("Audiobookshelf", row.providerLabel)
        assertEquals("Home shelf", row.label)
        assertEquals("1 library enabled", row.enabledLibraryDescription)
        assertEquals("Connected", row.statusLabel)
        assertEquals(1, gateway.discoveryCalls)
    }

    @Test
    fun cancelledAddLeavesExistingSourceRowsIntact() = runTest {
        val gateway = FakeGateway(connectedState())
        val vm = RemoteSourcesViewModel(gateway, FakePlexAuthorizationLauncher(cancelled = true))
        advanceUntilIdle()

        vm.startPlex()
        advanceUntilIdle()

        assertEquals(1, vm.state.value.rows.size)
        assertTrue(vm.state.value.errorMessage.isNullOrBlank())
    }

    @Test
    fun dismissingPlexSetupCancelsThePollingJobAndPendingAuthorization() = runTest {
        val gateway = FakeGateway(connectedState())
        val launcher = BlockingPlexAuthorizationLauncher()
        val vm = RemoteSourcesViewModel(gateway, launcher)

        vm.startPlex()
        advanceUntilIdle()
        vm.dismissAdd()
        advanceUntilIdle()

        assertTrue(launcher.cancelled)
        assertEquals(1, gateway.cancelPlexCalls)
        assertTrue(vm.state.value.addMode == null)
    }

    @Test
    fun removalCopySeparatesPartialTransferDeletionFromVerifiedBooks() {
        assertEquals(
            "This removes the source, its saved library index, artwork, and incomplete transfers. Verified offline books and their records stay on this device.",
            remoteSourceRemovalDescription(),
        )
    }

    @Test
    fun togglingProgressSyncUpdatesRowAndGatewayState() = runTest {
        val gateway = FakeGateway(connectedState())
        val vm = RemoteSourcesViewModel(gateway, FakePlexAuthorizationLauncher())
        advanceUntilIdle()
        assertTrue(vm.state.value.rows.single().supportsProgressSync)
        assertTrue(!vm.state.value.rows.single().syncProgress)

        vm.setProgressSyncEnabled("home", true)
        advanceUntilIdle()

        assertTrue(vm.state.value.rows.single().syncProgress)
        assertEquals(null, vm.state.value.errorMessage)
    }

    @Test
    fun progressSyncToggleFailureShowsASafeErrorMessage() = runTest {
        val gateway = FakeGateway(connectedState()).apply {
            progressSyncError = IOException("private token=secret")
        }
        val vm = RemoteSourcesViewModel(gateway, FakePlexAuthorizationLauncher())
        advanceUntilIdle()

        vm.setProgressSyncEnabled("home", true)
        advanceUntilIdle()

        val message = vm.state.value.errorMessage
        assertTrue(!message.isNullOrBlank())
        assertTrue(!message.orEmpty().contains("secret"))
        assertTrue(!vm.state.value.rows.single().syncProgress)
    }

    @Test
    fun initialPlexSelectionOnlyEnablesOneClearlyNamedAudiobookLibrary() {
        val books = SourceLibrary("3", "Audio Books")
        val music = SourceLibrary("4", "Music")
        assertEquals(books, initialPlexLibrary(false, listOf(books, music)))
        assertEquals(null, initialPlexLibrary(false, listOf(music)))
        assertEquals(null, initialPlexLibrary(true, listOf(books)))
        assertEquals(null, initialPlexLibrary(false, listOf(books, SourceLibrary("5", "Audiobooks"))))
    }

    @Test
    fun selectingOneServerClosesPickerAndShowsLibrarySelection() = runTest {
        val gateway = FakeGateway(connectedState())
        val servers = listOf(PlexSourceServer("First", "1", "https://one"), PlexSourceServer("Second", "2", "https://two"))
        gateway.servers = servers
        val vm = RemoteSourcesViewModel(gateway, FakePlexAuthorizationLauncher())
        vm.startPlex()
        advanceUntilIdle()
        assertEquals(servers, vm.state.value.plexServers)
        vm.selectPlexServer(servers.first())
        advanceUntilIdle()
        assertEquals(null, vm.state.value.addMode)
        assertEquals(1, gateway.cancelPlexCalls)
    }

    @Test
    fun failedServerSignInKeepsTheFormOpenWithAnErrorToCorrect() = runTest {
        val gateway = FakeGateway(connectedState()).apply {
            addError = SSLHandshakeException("wrong version number")
        }
        val vm = RemoteSourcesViewModel(gateway, FakePlexAuthorizationLauncher())
        advanceUntilIdle()

        vm.showAudiobookshelfForm()
        vm.addAudiobookshelf("100.83.58.45:13378", "Surye", "secret", "Aurora", false)
        advanceUntilIdle()

        assertEquals(AddSourceMode.AUDIOBOOKSHELF, vm.state.value.addMode)
        val message = vm.state.value.errorMessage
        assertTrue(!message.isNullOrBlank())
        assertTrue(message.orEmpty().contains("http://"))
        assertTrue(!message.orEmpty().contains("secret"))

        vm.clearError()
        assertEquals(null, vm.state.value.errorMessage)
    }

    private fun connectedState() = RemoteConnectionState(
        connections = listOf(
            RemoteConnectionStatus(
                config = RemoteConnectionConfig(
                    connectionId = "home", provider = RemoteProvider.AUDIOBOOKSHELF, displayName = "Home shelf",
                    address = "https://books.example/", username = "reader", userId = "u1", credentialRef = "credential:home",
                    enabledLibraryIds = setOf("library-a"),
                ),
                authState = RemoteConnectionAuthState.CONNECTED,
            ),
        ),
    )
}

private class FakeGateway(initial: RemoteConnectionState) : RemoteSourcesGateway {
    override val connections = MutableStateFlow(initial)
    var cancelPlexCalls = 0
    var addError: Throwable? = null
    override suspend fun addAudiobookshelf(server: String, username: String, password: String, displayName: String, cleartextAcknowledged: Boolean): Result<Unit> =
        addError?.let { Result.failure(it) } ?: Result.success(Unit)
    override suspend fun beginPlexAuthorization() = Result.success(PlexAuthorizationRequest("https://plex.example/auth"))
    var servers = emptyList<PlexSourceServer>()
    override suspend fun completePlexAuthorization() = Result.success(servers)
    override suspend fun cancelPlexAuthorization(): Result<Unit> {
        cancelPlexCalls += 1
        return Result.success(Unit)
    }
    override suspend fun selectPlexServer(server: PlexSourceServer) = Result.success(Unit)
    override suspend fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean) = Result.success(Unit)
    var progressSyncError: Throwable? = null
    override suspend fun setProgressSyncEnabled(connectionId: String, enabled: Boolean): Result<Unit> {
        progressSyncError?.let { return Result.failure(it) }
        val current = connections.value
        connections.value = current.copy(
            connections = current.connections.map { status ->
                if (status.config.connectionId == connectionId) {
                    status.copy(config = status.config.copy(syncProgress = enabled))
                } else {
                    status
                }
            },
        )
        return Result.success(Unit)
    }
    override suspend fun rename(connectionId: String, label: String) = Result.success(Unit)
    var discoveryCalls = 0
    override suspend fun discoverLibraries(connectionId: String): Result<Unit> {
        discoveryCalls++
        return Result.success(Unit)
    }
    override suspend fun reconnect(connectionId: String) = Result.success(Unit)
    override suspend fun remove(connectionId: String) = Result.success(Unit)
}

private class FakePlexAuthorizationLauncher(private val cancelled: Boolean = false) : PlexAuthorizationLauncher {
    override fun open(url: String) = Unit
    override suspend fun awaitReturnOrCancellation(): Boolean = !cancelled
}

private class BlockingPlexAuthorizationLauncher : PlexAuthorizationLauncher {
    var cancelled = false
    override fun open(url: String) = Unit
    override suspend fun awaitReturnOrCancellation(): Boolean = try {
        awaitCancellation()
    } finally {
        cancelled = true
    }
}
