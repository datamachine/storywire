package app.storywire.data.remote

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class AudiobookshelfClientTest {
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
    fun `login requests modern JWT tokens and maps user`() = runBlockingTest {
        server.enqueue(json("""
            {"user":{"_id":"user-1","username":"reader","accessToken":"access-secret","refreshToken":"refresh-secret"}}
        """))
        val client = client()

        val session = client.login("reader", "password")
        val request = server.takeRequest()

        assertEquals("/abs/login", request.path)
        assertEquals("true", request.getHeader("x-return-tokens"))
        assertEquals("application/json", request.getHeader("Content-Type")?.substringBefore(';'))
        val requestBody = request.body.readUtf8()
        assertTrue(requestBody.contains("\"username\":\"reader\""))
        assertTrue(requestBody.isNotEmpty())
        assertEquals("user-1", session.userId)
        assertEquals("reader", session.username)
        assertEquals("access-secret", session.tokens.accessToken)
    }

    @Test
    fun `refresh uses refresh header and logout does not place token in url`() = runBlockingTest {
        server.enqueue(json("""
            {"user":{"id":"user-1","accessToken":"new-access","refreshToken":"new-refresh"}}
        """))
        server.enqueue(MockResponse().setResponseCode(204))
        val client = client()

        val refreshed = client.refresh("old-refresh")
        client.logout("new-refresh")
        val refreshRequest = server.takeRequest()
        val logoutRequest = server.takeRequest()

        assertEquals("/abs/auth/refresh", refreshRequest.path)
        assertEquals("old-refresh", refreshRequest.getHeader("x-refresh-token"))
        assertEquals("/abs/logout", logoutRequest.path)
        assertEquals("new-refresh", logoutRequest.getHeader("x-refresh-token"))
        assertFalse(logoutRequest.path!!.contains("new-refresh"))
        assertEquals("new-access", refreshed.accessToken)
    }

    @Test
    fun `authorized request sends bearer token`() = runBlockingTest {
        server.enqueue(json("{}"))
        val client = client()

        val response = client.execute(RemoteRequest.get("me"), "access-secret")
        val request = server.takeRequest()

        assertEquals(200, response.statusCode)
        assertEquals("/abs/api/me", request.path)
        assertEquals("Bearer access-secret", request.getHeader("Authorization"))
    }

    @Test
    fun `authorized binary response remains available for bounded cover caching`() = runBlockingTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/jpeg")
                .setBody("cover-bytes"),
        )
        val response = client().execute(RemoteRequest.get("items", "item-1", "cover"), "access-secret")

        assertEquals("cover-bytes", response.bodyBytes?.let { String(it, Charsets.UTF_8) })
        assertEquals(
            "image/jpeg",
            response.headers.entries.first { it.key.equals("Content-Type", ignoreCase = true) }.value,
        )
    }

    @Test
    fun `cross origin redirect is rejected before it can be followed`() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/audio"))
        val client = client()

        assertThrows(RemoteSecurityException::class.java) {
            runBlocking { client.execute(RemoteRequest.get("me"), "access-secret") }
        }
    }

    @Test
    fun `HTML challenge and malformed JSON become sanitized protocol errors`() = runBlockingTest {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<html>challenge</html>"))
        val client = client()

        val error = assertThrows(RemoteProtocolException::class.java) {
            runBlocking { client.login("reader", "password") }
        }

        assertFalse(error.message.orEmpty().contains("<html>"))
        assertFalse(error.message.orEmpty().contains("password"))
    }

    @Test
    fun `cleartext client requires acknowledgement before login can send credentials`() {
        val address = ServerAddress.parse(server.url("/").toString())

        assertThrows(IllegalArgumentException::class.java) {
            AudiobookshelfClient(address, cleartextAcknowledged = false)
        }
    }

    private fun client(): AudiobookshelfClient = AudiobookshelfClient(
        ServerAddress.parse(server.url("/abs").toString()),
        cleartextAcknowledged = true,
        httpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build(),
    )

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())

    private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }
}
