package com.omnitome.data.remote

import android.net.Uri
import com.omnitome.model.Book
import com.omnitome.model.source.RemoteProvider
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.ResolvedPlaybackSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class AudiobookshelfSourceTest {
    private val account = SourceAccount("connection-source", "user-source")

    @Test
    fun `source facade uses authenticated paginated endpoint`() = runBlocking {
        val transport = FixtureTransport(resource("library-page-1.json"))
        val source = AudiobookshelfSource(TokenCoordinator(transport, Store()), account)

        val page = source.books("synthetic-library-001", 0)

        assertEquals(listOf("libraries", "synthetic-library-001", "items"), transport.lastRequest?.path)
        assertEquals("100", transport.lastRequest?.query?.get("limit"))
        assertEquals(1, page.nextPage)
    }

    @Test
    fun sourceFacadeRejectsABookFromAnotherAccount() = runBlocking {
        val source = AudiobookshelfSource(
            TokenCoordinator(FixtureTransport("{}"), Store()),
            account,
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                source.book(
                    com.omnitome.model.source.SourceBookRef(
                        SourceAccount("other-connection", "other-user"),
                        "library",
                        "item",
                    ),
                )
            }
        }
        Unit
    }

    @Test
    fun adapterExposesAccountScopedCapabilitiesAndRejectsForeignCoverBeforeLookup() = runBlocking {
        val source = AudiobookshelfSource(TokenCoordinator(FixtureTransport("{}"), Store()), account)
        var coverLookups = 0
        val resolver = object : RemotePlaybackResolver {
            override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession = error("unused")
            override suspend fun closeSession(sessionId: String) = error("unused")
            override fun dataSourceFactory() = error("unused")
        }
        val backend = object : RemoteDownloadBackend {
            override val account = this@AudiobookshelfSourceTest.account
            override suspend fun refreshBook(ref: SourceBookRef) = error("unused")
            override suspend fun stream(
                request: AudioDownloadRequest,
                onResponse: suspend (AudioDownloadResponse) -> Unit,
                sink: suspend (ByteArray) -> Unit,
            ): AudioDownloadResponse = error("unused")
        }
        val adapter = AudiobookshelfSourceAdapter(
            source = source,
            cover = { _: SourceBookRef ->
                coverLookups++
                Uri.EMPTY
            },
            playbackResolver = resolver,
            downloadBackend = backend,
        )

        assertEquals(RemoteProvider.AUDIOBOOKSHELF, adapter.provider)
        assertEquals(account, adapter.account)
        assertSame(resolver, adapter.playbackResolver)
        assertSame(backend, adapter.downloadBackend)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                adapter.cover(SourceBookRef(SourceAccount("other-connection", "other-user"), "library", "item"))
            }
        }
        assertEquals(0, coverLookups)
    }

    @Test
    fun fakeAdapterRejectsForeignBookBeforeStartingANetworkOperation() = runBlocking {
        val adapter = FakeRemoteSourceAdapter(account)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                adapter.book(SourceBookRef(SourceAccount("other-connection", "other-user"), "library", "item"))
            }
        }

        assertEquals(0, adapter.networkOperations)
    }

    private class Store : TokenStore {
        private var pair: TokenPair? = TokenPair("access", "refresh")
        override suspend fun read(): TokenPair? = pair
        override suspend fun write(pair: TokenPair) { this.pair = pair }
        override suspend fun clear() { pair = null }
    }

    private class FixtureTransport(private val page: String) : RemoteAuthTransport {
        var lastRequest: RemoteRequest? = null
        override suspend fun login(username: String, password: String): AuthenticatedSession = error("unused")
        override suspend fun refresh(refreshToken: String): TokenPair = TokenPair("access", "refresh")
        override suspend fun logout(refreshToken: String) = Unit
        override suspend fun execute(request: RemoteRequest, accessToken: String): RemoteResponse {
            lastRequest = request
            return RemoteResponse(200, page)
        }
    }

    private fun resource(name: String): String =
        checkNotNull(javaClass.classLoader?.getResource("audiobookshelf/$name")).readText()

    private class FakeRemoteSourceAdapter(override val account: SourceAccount) : RemoteSourceAdapter {
        var networkOperations = 0
            private set
        override val provider = RemoteProvider.AUDIOBOOKSHELF
        override val playbackResolver: RemotePlaybackResolver = object : RemotePlaybackResolver {
            override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession = error("unused")
            override suspend fun closeSession(sessionId: String) = error("unused")
            override fun dataSourceFactory() = error("unused")
        }
        override val downloadBackend: RemoteDownloadBackend = object : RemoteDownloadBackend {
            override val account = this@FakeRemoteSourceAdapter.account
            override suspend fun refreshBook(ref: SourceBookRef): Book = error("unused")
            override suspend fun stream(
                request: AudioDownloadRequest,
                onResponse: suspend (AudioDownloadResponse) -> Unit,
                sink: suspend (ByteArray) -> Unit,
            ): AudioDownloadResponse = error("unused")
        }

        override suspend fun libraries(): List<SourceLibrary> = emptyList()

        override suspend fun books(libraryId: String, page: Int): SourcePage = SourcePage(emptyList(), null)

        override suspend fun book(ref: SourceBookRef): Book {
            requireOwned(ref)
            networkOperations++
            error("unused")
        }

        override suspend fun cover(ref: SourceBookRef): Uri? {
            requireOwned(ref)
            networkOperations++
            return null
        }

        private fun requireOwned(ref: SourceBookRef) {
            require(ref.account == account) { "Source account does not match the active connection" }
        }
    }
}
