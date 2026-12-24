package app.storywire.data.remote

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class PlexClientTest {
    private val server = MockWebServer().apply { start() }
    private val other = MockWebServer().apply { start() }
    @After fun cleanup() { server.shutdown(); other.shutdown() }

    private fun auth() = PlexAuthClient("storywire-test", accountEndpoint = ServerAddress.parse(server.url("/").toString()), cleartextAcknowledged = true)

    @Test fun playbackIdentifiesStorywireToPlex() {
        val headers = plexClient(server).mediaHeaders(server.url("/library/parts/11/file.m4b").toString())
        assertEquals("Storywire", headers["X-Plex-Product"])
        assertEquals("Storywire", headers["X-Plex-Device-Name"])
        assertEquals("Android", headers["X-Plex-Platform"])
        assertEquals("server-secret", headers["X-Plex-Token"])
    }

    @Test fun `creates strong pin and polls completed token with client identity`() = runBlocking {
        server.enqueue(MockResponse().setBody(plexFixture("pin-created.json")))
        server.enqueue(MockResponse().setBody(plexFixture("pin-complete.json")))
        val client = auth()
        val pin = client.beginPin()
        assertEquals("12345", pin.id)
        assertTrue(pin.linkUrl.startsWith("https://app.plex.tv/auth#?"))
        assertTrue(pin.linkUrl.contains("code=sanitized-strong-pin"))
        assertFalse(pin.linkUrl.contains("forwardUrl"))
        assertTrue(pin.linkUrl.contains("clientID=storywire-test"))
        val created = server.takeRequest()
        assertEquals("POST", created.method)
        assertEquals("true", created.requestUrl?.queryParameter("strong"))
        assertEquals("application/json", created.getHeader("Accept"))
        assertEquals("storywire-test", created.getHeader("X-Plex-Client-Identifier"))
        assertEquals("Storywire", created.getHeader("X-Plex-Product"))
        assertEquals("Storywire", created.getHeader("X-Plex-Device-Name"))
        assertEquals("Android", created.getHeader("X-Plex-Platform"))
        val result = client.pollPin(pin.id) as PlexAuthorizationResult.Authorized
        assertEquals("SANITIZED-ACCOUNT-TOKEN", result.accountToken)
        assertFalse(result.toString().contains(result.accountToken))
        assertEquals("/api/v2/pins/12345", server.takeRequest().path)
    }

    @Test fun `pending and expired pins do not authorize`() = runBlocking {
        server.enqueue(MockResponse().setBody(plexFixture("pin-created.json")))
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(PlexAuthorizationResult.Pending, auth().pollPin("12345"))
        assertEquals(PlexAuthorizationResult.Expired, auth().pollPin("12345"))
    }

    @Test fun `cancelled polling cancels the in flight call`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val poll = launch(Dispatchers.IO) { auth().pollPin("12345") }
        assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) })
        withTimeout(2000) { poll.cancelAndJoin() }
        assertTrue(poll.isCancelled)
    }

    @Test fun `discovery extracts server token without visiting resource origins`() = runBlocking {
        server.enqueue(MockResponse().setBody(plexFixture("server-resource.json").replace("https://arbitrary.example:32400", other.url("/").toString())))
        val resources = auth().discoverServers("SANITIZED-ACCOUNT-TOKEN")
        assertEquals(1, resources.size)
        assertEquals("sanitized-machine", resources.single().machineIdentifier)
        assertEquals("SANITIZED-SERVER-TOKEN", resources.single().accessToken)
        assertFalse(resources.toString().contains("SANITIZED-SERVER-TOKEN"))
        assertEquals(0, other.requestCount)
        val request = server.takeRequest()
        assertEquals("SANITIZED-ACCOUNT-TOKEN", request.getHeader("X-Plex-Token"))
        assertEquals("/api/v2/resources", request.requestUrl?.encodedPath)
    }

    @Test fun `account and server clients reject external redirects even with redirect enabled input client`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/steal")))
        assertThrows(RemoteSecurityException::class.java) { runBlocking { auth().discoverServers("account-secret") } }
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/steal")))
        val client = PlexServerClient(ServerAddress.parse(server.url("/").toString()), "server-secret", "device", true, OkHttpClient())
        assertThrows(RemoteSecurityException::class.java) { runBlocking { client.libraries() } }
        assertEquals(0, other.requestCount)
    }

    @Test fun `server uses section routes JSON and selected server token`() = runBlocking {
        server.enqueue(MockResponse().setBody(plexFixture("music-sections.json")))
        val client = PlexServerClient(ServerAddress.parse(server.url("/").toString()), "server-secret", "device", true)
        assertTrue(client.libraries().contains("music-one"))
        val request = server.takeRequest()
        assertEquals("/library/sections", request.path)
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals("server-secret", request.getHeader("X-Plex-Token"))
    }

    @Test fun `server supplied redirect queries are rejected before another request`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/library/sections?token=secret"))
        server.enqueue(MockResponse().setBody(plexFixture("music-sections.json")))
        assertThrows(RemoteSecurityException::class.java) { runBlocking { plexClient(server).libraries() } }
        assertEquals(1, server.requestCount)
    }
}

internal fun plexFixture(name: String): String = checkNotNull(PlexClientTest::class.java.classLoader?.getResource("plex/$name")).readText()
