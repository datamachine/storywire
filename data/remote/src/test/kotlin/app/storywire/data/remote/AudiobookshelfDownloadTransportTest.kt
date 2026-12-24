package app.storywire.data.remote

import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AudiobookshelfDownloadTransportTest {
    private lateinit var server: MockWebServer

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
    fun resumesWithRangeAndIfRangeAndStreamsBytes() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 5-9/10")
                .setHeader("ETag", "\"etag-a\"")
                .setBody("56789"),
        )
        val account = SourceAccount("connection", "user")
        val ref = SourcePartRef(SourceBookRef(account, "library", "item"), "file-1")
        val transport = transport(account)
        val chunks = mutableListOf<String>()

        val response = transport.stream(
            AudioDownloadRequest(ref, offsetBytes = 5L, ifRange = "\"etag-a\""),
        ) { bytes -> chunks += bytes.decodeToString() }
        val request = server.takeRequest(2, TimeUnit.SECONDS)

        assertEquals(206, response.statusCode)
        assertEquals(10L, response.totalLength)
        assertEquals(listOf("56789"), chunks)
        assertEquals("/abs/api/items/item/file/file-1", request?.path)
        assertEquals("bytes=5-", request?.getHeader("Range"))
        assertEquals("\"etag-a\"", request?.getHeader("If-Range"))
        assertTrue(request?.getHeader("Authorization") == "Bearer access")
    }

    @Test
    fun aFullResponseIsReturnedForCoordinatorRestartHandling() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("restart"))
        val account = SourceAccount("connection", "user")
        val ref = SourcePartRef(SourceBookRef(account, "library", "item"), "file-1")
        val chunks = mutableListOf<String>()

        val response = transport(account).stream(
            AudioDownloadRequest(ref, offsetBytes = 5L, ifRange = "\"etag-a\""),
        ) { bytes -> chunks += bytes.decodeToString() }

        assertEquals(200, response.statusCode)
        assertEquals(listOf("restart"), chunks)
    }

    private fun transport(account: SourceAccount): AudiobookshelfDownloadTransport {
        val address = ServerAddress.parse(server.url("/abs/").toString())
        val client = AudiobookshelfClient(
            address,
            cleartextAcknowledged = true,
            httpClient = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build(),
        )
        val coordinator = TokenCoordinator(client, TestTokenStore(TokenPair("access", "refresh")))
        return AudiobookshelfDownloadTransport(coordinator, address, account) { error("unused") }
    }

    private class TestTokenStore(private var pair: TokenPair?) : TokenStore {
        override suspend fun read(): TokenPair? = pair
        override suspend fun write(pair: TokenPair) { this.pair = pair }
        override suspend fun clear() { pair = null }
    }
}
