package app.storywire.player.di

import app.storywire.data.remote.RemoteSourceAdapter
import app.storywire.data.remote.RemoteConnectionConfig
import app.storywire.data.remote.AudioDownloadRequest
import app.storywire.data.remote.AudioDownloadResponse
import app.storywire.data.remote.RemoteDownloadBackend
import app.storywire.data.remote.RemoteProgressSync
import app.storywire.model.Book
import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import app.storywire.playback.RemotePlaybackResolver
import app.storywire.playback.ResolvedPlaybackSession
import androidx.media3.datasource.DataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConnectionRegistryTest {
    @Test
    fun transferErrorsUseConfiguredConnectionNameOrProviderFallback() {
        val named = RemoteConnectionConfig(
            connectionId = "named", provider = RemoteProvider.PLEX, displayName = "Plex at Home",
            address = "https://plex.example", userId = "reader", credentialRef = "credential:named",
        )
        val unnamed = named.copy(provider = RemoteProvider.AUDIOBOOKSHELF, displayName = "")

        assertEquals("Plex at Home", named.downloadSourceLabel())
        assertEquals("Audiobookshelf", unnamed.downloadSourceLabel())
        assertEquals("Remote source", null.downloadSourceLabel())
    }

    @Test
    fun identicalProviderSessionIdsCloseThroughTheirExactOwner() {
        val owners = IdentitySessionOwners<String>()
        val first = session(SourceAccount("first", "reader"))
        val second = session(SourceAccount("second", "reader"))
        owners.put(first, "first-owner")
        owners.put(second, "second-owner")

        assertEquals("second-owner", owners.remove(second))
        assertEquals("first-owner", owners.remove(first))
    }
    @Test
    fun entriesKeepIdenticalItemIdsDistinctAndRouteBySourceAccount() = runTest {
        val router = ConnectionEntryRouter()
        val first = FakeAdapter(SourceAccount("first", "reader"), "first")
        val second = FakeAdapter(SourceAccount("second", "reader"), "second")
        router.install(first)
        router.install(second)

        val firstBook = router.books(first.account, "library", 0).getOrThrow().items.single()
        val secondBook = router.books(second.account, "library", 0).getOrThrow().items.single()

        assertEquals("same-item", firstBook.ref.itemId)
        assertEquals("same-item", secondBook.ref.itemId)
        assertFalse(firstBook.ref == secondBook.ref)
        assertEquals("first", firstBook.title)
        assertEquals("second", secondBook.title)
    }

    @Test
    fun removingOneEntryDoesNotAffectOtherEntries() = runTest {
        val router = ConnectionEntryRouter()
        val first = FakeAdapter(SourceAccount("first", "reader"), "first")
        val second = FakeAdapter(SourceAccount("second", "reader"), "second")
        val third = FakeAdapter(SourceAccount("third", "reader"), "third")
        router.install(first)
        router.install(second)
        router.install(third)

        router.remove("third")

        assertEquals("first", router.books(first.account, "library", 0).getOrThrow().items.single().title)
        assertEquals("second", router.books(second.account, "library", 0).getOrThrow().items.single().title)
        assertNull(router.adapterFor(third.account))
    }

    @Test
    fun lateRequestCannotPublishAfterItsEntryIsRemoved() = runTest {
        val router = ConnectionEntryRouter()
        val adapter = FakeAdapter(SourceAccount("late", "reader"), "late", pauseBooks = true)
        router.install(adapter)
        val request = async { router.books(adapter.account, "library", 0) }
        adapter.awaitBookRequest()

        router.remove("late")

        val failure = runCatching { request.await() }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test
    fun inFlightDownloadIsCancelledWithItsConnection() = runTest {
        val router = ConnectionEntryRouter()
        val adapter = FakeAdapter(SourceAccount("download", "reader"), "download")
        router.install(adapter)
        val backend = checkNotNull(router.downloadBackendFor(adapter.account))
        val request = async {
            backend.stream(
                AudioDownloadRequest(
                    SourcePartRef(SourceBookRef(adapter.account, "library", "book"), "part"),
                    0L,
                    null,
                ),
                sink = {},
            )
        }
        adapter.awaitDownloadRequest()

        router.remove("download")

        val failure = runCatching { request.await() }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test
    fun progressSyncForIsAccountScopedAndCancelsInFlightWorkOnRemoval() = runTest {
        val router = ConnectionEntryRouter()
        val account = SourceAccount("sync", "reader")
        val started = CompletableDeferred<Unit>()
        val sync = object : RemoteProgressSync {
            override val account: SourceAccount = account
            override suspend fun fetchProgress(ref: SourceBookRef): RemoteBookProgress? {
                started.complete(Unit)
                awaitCancellation()
            }
            override suspend fun pushProgress(ref: SourceBookRef, progress: RemoteBookProgress) = Unit
        }
        router.install(FakeAdapter(account, "sync", progressSyncImpl = sync))
        val routed = checkNotNull(router.progressSyncFor(account))
        assertNull(router.progressSyncFor(SourceAccount("sync", "other")))

        val request = async { routed.fetchProgress(SourceBookRef(account, "library", "book")) }
        started.await()
        router.remove("sync")

        val failure = runCatching { request.await() }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    private class FakeAdapter(
        override val account: SourceAccount,
        private val name: String,
        private val pauseBooks: Boolean = false,
        private val progressSyncImpl: RemoteProgressSync? = null,
    ) : RemoteSourceAdapter {
        override val provider = RemoteProvider.AUDIOBOOKSHELF
        override val progressSync: RemoteProgressSync? get() = progressSyncImpl
        private var requested = false
        private var downloadRequested = false
        private var released = false

        override suspend fun libraries(): List<SourceLibrary> = listOf(SourceLibrary("library", name))
        override suspend fun books(libraryId: String, page: Int): SourcePage {
            requested = true
            while (!released && pauseBooks) delay(1)
            return SourcePage(listOf(app.storywire.model.source.SourceBookSummary(
                SourceBookRef(account, libraryId, "same-item"), name, null,
            )), null)
        }
        override suspend fun book(ref: SourceBookRef): Book = error("unused")
        override suspend fun cover(ref: SourceBookRef) = null
        override val playbackResolver: RemotePlaybackResolver get() = error("unused")
        override val downloadBackend: RemoteDownloadBackend = object : RemoteDownloadBackend {
            override val account = this@FakeAdapter.account
            override suspend fun refreshBook(ref: SourceBookRef): Book = error("unused")
            override suspend fun stream(
                request: AudioDownloadRequest,
                onResponse: suspend (AudioDownloadResponse) -> Unit,
                sink: suspend (ByteArray) -> Unit,
            ): AudioDownloadResponse {
                downloadRequested = true
                awaitCancellation()
            }
        }

        suspend fun awaitBookRequest() {
            while (!requested) delay(1)
        }
        suspend fun awaitDownloadRequest() {
            while (!downloadRequested) delay(1)
        }
        fun releaseBookRequest() { released = true }
    }

    private fun session(account: SourceAccount) = ResolvedPlaybackSession(
        id = "provider-session-id",
        book = SourceBookRef(account, "library", "book"),
        parts = emptyList(),
        dataSourceFactory = DataSource.Factory { error("unused") },
    )
}
