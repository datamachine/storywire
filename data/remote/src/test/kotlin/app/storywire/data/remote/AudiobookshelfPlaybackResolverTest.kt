package app.storywire.data.remote

import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudiobookshelfPlaybackResolverTest {
    private lateinit var server: MockWebServer
    private val account = SourceAccount("connection-playback", "user-playback")
    private val book = SourceBookRef(account, "library-1", "item-1")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `direct play negotiation returns checked prefix-bound routes`() = runBlocking {
        server.enqueue(json("""
            {
              "id":"session-1",
              "playMethod":0,
              "audioTracks":[
                {"index":1,"startOffset":0,"duration":61.25,"title":"Part 2","contentUrl":"/api/items/item-1/file/audio-2","mimeType":"audio/mpeg","metadata":{"ino":"audio-2"}},
                {"index":0,"startOffset":0,"duration":60,"title":"Part 1","contentUrl":"/api/items/item-1/file/audio-1","mimeType":"audio/mpeg","metadata":{"ino":"audio-1"}}
              ]
            }
        """))
        val resolver = resolver()

        val session = resolver.openBook(book)
        val request = server.takeRequest()

        assertEquals("/abs/api/items/item-1/play", request.path)
        assertEquals("Bearer access", request.getHeader("Authorization"))
        assertTrue(request.body.readUtf8().contains("\"clientVersion\":\"test\""))
        assertEquals(listOf("audio-1", "audio-2"), session.parts.map { it.ref.audioFileId })
        assertEquals(listOf(60_000L, 61_250L), session.parts.map { it.durationMs })
        assertEquals("http://${server.hostName}:${server.port}/abs/api/items/item-1/file/audio-1", session.parts[0].uri)
        assertFalse(session.parts[0].uri.contains("access"))
    }

    @Test
    fun `transcode session is rejected explicitly`() = runBlocking {
        server.enqueue(json("""{"id":"session-1","playMethod":1,"audioTracks":[]}"""))

        assertThrows(RemoteUnsupportedPlaybackException::class.java) { runBlocking { resolver().openBook(book) } }
        Unit
    }

    @Test
    fun `cross origin media route is rejected`() = runBlocking {
        server.enqueue(json("""{"id":"session-1","playMethod":0,"audioTracks":[{"index":0,"duration":1,"contentUrl":"https://evil.example/audio","mimeType":"audio/mpeg","metadata":{"ino":"audio-1"}}]}"""))

        assertThrows(RemoteSecurityException::class.java) { runBlocking { resolver().openBook(book) } }
        Unit
    }

    @Test
    fun `query bearing media route is rejected before it becomes a playback session URI`() = runBlocking {
        server.enqueue(json("""{"id":"session-1","playMethod":0,"audioTracks":[{"index":0,"duration":1,"contentUrl":"/api/items/item-1/file/audio?token=private-token","mimeType":"audio/mpeg","metadata":{"ino":"audio-1"}}]}"""))

        assertThrows(RemoteSecurityException::class.java) { runBlocking { resolver().openBook(book) } }
        assertEquals("Bearer access", server.takeRequest().getHeader("Authorization"))
        Unit
    }

    @Test
    fun `token free route retains authenticated media factory`() = runBlocking {
        server.enqueue(json("""{"id":"session-1","playMethod":0,"audioTracks":[{"index":0,"duration":1,"contentUrl":"/api/items/item-1/file/audio","mimeType":"audio/mpeg","metadata":{"ino":"audio-1"}}]}"""))
        val resolver = resolver()
        val session = resolver.openBook(book)

        assertFalse(session.parts.single().uri.contains("?"))
        assertNotNull(resolver.dataSourceFactory().createDataSource())
        assertEquals("Bearer access", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun `close uses session route and refresh-free non replayable request`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))

        resolver().closeSession("session-1")
        val request = server.takeRequest()

        assertEquals("/abs/api/session/session-1/close", request.path)
        assertEquals("Bearer access", request.getHeader("Authorization"))
    }

    private fun resolver(): AudiobookshelfPlaybackResolver {
        val address = ServerAddress.parse(server.url("/abs").toString())
        val client = AudiobookshelfClient(address, cleartextAcknowledged = true)
        return AudiobookshelfPlaybackResolver(
            coordinator = TokenCoordinator(client, Store()),
            address = address,
            account = account,
            clientVersion = "test",
        )
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())

    private class Store : TokenStore {
        private var pair: TokenPair? = TokenPair("access", "refresh")
        override suspend fun read(): TokenPair? = pair
        override suspend fun write(pair: TokenPair) { this.pair = pair }
        override suspend fun clear() { pair = null }
    }
}
