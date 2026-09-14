package com.omnitome.app.ui.connection

import com.omnitome.app.di.RemoteConnectionAuthState
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.RemoteConnectionStatus
import com.omnitome.data.remote.RemoteConnectionConfig
import com.omnitome.model.source.RemoteProvider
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
    override suspend fun addAudiobookshelf(server: String, username: String, password: String, displayName: String, cleartextAcknowledged: Boolean) = Result.success(Unit)
    override suspend fun beginPlexAuthorization() = Result.success(PlexAuthorizationRequest("https://plex.example/auth"))
    override suspend fun completePlexAuthorization() = Result.success(emptyList<PlexSourceServer>())
    override suspend fun cancelPlexAuthorization(): Result<Unit> {
        cancelPlexCalls += 1
        return Result.success(Unit)
    }
    override suspend fun selectPlexServer(server: PlexSourceServer) = Result.success(Unit)
    override suspend fun setLibraryEnabled(connectionId: String, libraryId: String, enabled: Boolean) = Result.success(Unit)
    override suspend fun rename(connectionId: String, label: String) = Result.success(Unit)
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
