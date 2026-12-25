package app.storywire.data.remote

import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudiobookshelfProgressSyncTest {
    private lateinit var server: MockWebServer
    private val account = SourceAccount("connection-1", "user-1")
    private val ref = SourceBookRef(account, "library-1", "item-1")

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
    fun `fetch parses current time duration completion and last update`() = runBlockingTest {
        server.enqueue(json("""{"currentTime":42.5,"duration":100.0,"isFinished":false,"lastUpdate":12345}"""))
        val sync = progressSync()

        val progress = sync.fetchProgress(ref)
        val request = server.takeRequest()

        assertEquals(RemoteBookProgress(42_500L, 100_000L, false, 12_345L), progress)
        assertEquals("GET", request.method)
        assertEquals("/abs/api/me/progress/item-1", request.path)
        assertEquals("Bearer access-secret", request.getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `fetch treats a missing server progress record as unstarted`() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(404))
        val sync = progressSync()

        assertNull(sync.fetchProgress(ref))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `fetch rejects invalid numeric progress fields as protocol errors`() = runBlockingTest {
        server.enqueue(json("""{"currentTime":-1.0,"isFinished":false}"""))
        val sync = progressSync()
        assertThrows(RemoteProtocolException::class.java) {
            runBlocking { sync.fetchProgress(ref) }
        }

        server.enqueue(json("""{"currentTime":10.0,"duration":-5.0,"isFinished":false}"""))
        assertThrows(RemoteProtocolException::class.java) {
            runBlocking { sync.fetchProgress(ref) }
        }

        server.enqueue(json("""{"currentTime":10.0,"duration":"NaN","isFinished":false}"""))
        assertThrows(RemoteProtocolException::class.java) {
            runBlocking { sync.fetchProgress(ref) }
        }
    }

    @Test
    fun `push sends a json patch with progress fields and headers`() = runBlockingTest {
        server.enqueue(json("{}"))
        val sync = progressSync()

        sync.pushProgress(ref, RemoteBookProgress(12_500L, 100_000L, isComplete = false, updatedAtMs = 5L))
        val request = server.takeRequest()

        assertEquals("PATCH", request.method)
        assertEquals("/abs/api/me/progress/item-1", request.path)
        assertEquals("Bearer access-secret", request.getHeader("Authorization"))
        assertEquals("application/json; charset=utf-8", request.getHeader("Content-Type"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(12.5, body.getValue("currentTime").jsonPrimitive.double, 0.0001)
        assertEquals(100.0, body.getValue("duration").jsonPrimitive.double, 0.0001)
        assertEquals(0.125, body.getValue("progress").jsonPrimitive.double, 0.0001)
        assertFalse(body.getValue("isFinished").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `push reports completion and omits unknown duration`() = runBlockingTest {
        server.enqueue(json("{}"))
        val sync = progressSync()

        sync.pushProgress(ref, RemoteBookProgress(10_000L, durationMs = null, isComplete = true, updatedAtMs = 5L))
        val request = server.takeRequest()
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject

        assertEquals(10.0, body.getValue("currentTime").jsonPrimitive.double, 0.0001)
        assertFalse(body.containsKey("duration"))
        assertEquals(1.0, body.getValue("progress").jsonPrimitive.double, 0.0001)
        assertTrue(body.getValue("isFinished").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `push from a finished server item omits isFinished so the server keeps the new position`() = runBlockingTest {
        server.enqueue(json("""{"currentTime":50.0,"duration":100.0,"isFinished":true,"lastUpdate":1}"""))
        server.enqueue(json("{}"))
        val sync = progressSync()

        assertEquals(50_000L, sync.fetchProgress(ref)?.positionMs)
        sync.pushProgress(ref, RemoteBookProgress(60_000L, 100_000L, isComplete = false, updatedAtMs = 2L))

        server.takeRequest()
        val patch = server.takeRequest()
        val body = Json.parseToJsonElement(patch.body.readUtf8()).jsonObject
        assertEquals(60.0, body.getValue("currentTime").jsonPrimitive.double, 0.0001)
        assertFalse(body.containsKey("isFinished"))
    }

    @Test
    fun `401 refreshes the token once and retries the replayable patch`() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(json("""{"user":{"id":"user-1","accessToken":"new-access","refreshToken":"new-refresh"}}"""))
        server.enqueue(json("{}"))
        val tokens = FakeTokenStore(TokenPair("access-secret", "refresh-secret"))
        val sync = progressSync(tokens)

        sync.pushProgress(ref, RemoteBookProgress(5_000L, 100_000L, isComplete = false, updatedAtMs = 1L))

        val first = server.takeRequest()
        val refresh = server.takeRequest()
        val retry = server.takeRequest()
        assertEquals("PATCH", first.method)
        assertEquals("Bearer access-secret", first.getHeader("Authorization"))
        assertEquals("POST", refresh.method)
        assertEquals("/abs/auth/refresh", refresh.path)
        assertEquals("refresh-secret", refresh.getHeader("x-refresh-token"))
        assertEquals("PATCH", retry.method)
        assertEquals("Bearer new-access", retry.getHeader("Authorization"))
        assertEquals(first.body.readUtf8(), retry.body.readUtf8())
        assertEquals("new-access", tokens.read()?.accessToken)
    }

    @Test
    fun `403 and server errors propagate without refreshing credentials`() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(403))
        val sync = progressSync()

        val forbidden = assertThrows(RemoteHttpException::class.java) {
            runBlocking { sync.fetchProgress(ref) }
        }
        assertEquals(403, forbidden.statusCode)
        assertEquals(1, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(500))
        val failure = assertThrows(RemoteHttpException::class.java) {
            runBlocking { sync.pushProgress(ref, RemoteBookProgress(1_000L, 1_000L, false, 1L)) }
        }
        assertEquals(500, failure.statusCode)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `cross origin redirect is rejected before it can leak credentials`() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/progress"))
        val sync = progressSync()

        assertThrows(RemoteSecurityException::class.java) {
            runBlocking { sync.fetchProgress(ref) }
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `foreign source accounts are rejected before any network request`() = runBlockingTest {
        val sync = progressSync()
        val foreignRef = SourceBookRef(SourceAccount("other-connection", "user-1"), "library-1", "item-1")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.fetchProgress(foreignRef) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { sync.pushProgress(foreignRef, RemoteBookProgress(1_000L, 1_000L, false, 1L)) }
        }
        assertEquals(0, server.requestCount)
    }

    private fun progressSync(tokens: FakeTokenStore = FakeTokenStore(TokenPair("access-secret", "refresh-secret"))): AudiobookshelfProgressSync {
        val client = AudiobookshelfClient(
            ServerAddress.parse(server.url("/abs").toString()),
            cleartextAcknowledged = true,
            httpClient = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build(),
        )
        return AudiobookshelfProgressSync(TokenCoordinator(client, tokens), account)
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())

    private fun runBlockingTest(block: suspend () -> Unit) = runBlocking { block() }
}

private class FakeTokenStore(private var pair: TokenPair?) : TokenStore {
    override suspend fun read(): TokenPair? = pair
    override suspend fun write(pair: TokenPair) {
        this.pair = pair
    }
    override suspend fun clear() {
        pair = null
    }
}
