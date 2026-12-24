package app.storywire.data.remote

import app.storywire.model.source.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PlexDownloadTransportTest {
    private val server = MockWebServer().apply { start() }
    private val account = SourceAccount("plex", "user")
    private val ref = SourcePartRef(SourceBookRef(account, "music-one", "album-001"), "part-track-1")
    @After fun cleanup() { server.shutdown() }
    private fun backend() = PlexSource(plexClient(server), account).downloadBackend

    @Test fun `resumes original part with validators and response callback before bytes`() = runBlocking {
        enqueuePlexAlbum(server)
        val response = MockResponse().setResponseCode(206).setBody("56789")
        plexFixture("range-response.headers").lineSequence().filter(String::isNotBlank).forEach { response.addHeader(it) }
        server.enqueue(response)
        val events = mutableListOf<String>()
        val result = backend().stream(AudioDownloadRequest(ref, 5, "\"fixture-etag\""), { events += "headers" }) { events += it.decodeToString() }
        assertEquals(listOf("headers", "56789"), events)
        assertEquals(10L, result.totalLength)
        assertEquals("\"fixture-etag\"", result.etag)
        assertEquals("Wed, 01 Jan 2025 00:00:00 GMT", result.lastModified)
        server.takeRequest(); server.takeRequest()
        val request = server.takeRequest()
        assertEquals("/library/parts/11/file.m4b?download=1", request.path)
        assertEquals("bytes=5-", request.getHeader("Range"))
        assertEquals("\"fixture-etag\"", request.getHeader("If-Range"))
        assertEquals("server-secret", request.getHeader("X-Plex-Token"))
    }

    @Test fun `http errors preserve coordinator categories and never stream error bodies`() = runBlocking {
        for (status in listOf(401, 403, 416, 500, 503)) {
            enqueuePlexAlbum(server)
            server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Range", "bytes */10").setBody("error"))
            var bytes = 0
            val result = backend().stream(AudioDownloadRequest(ref, 5, null)) { bytes += it.size }
            assertEquals(status, result.statusCode)
            assertEquals(0, bytes)
        }
    }

    @Test fun `full response allows coordinator restart after stale validator`() = runBlocking {
        enqueuePlexAlbum(server)
        server.enqueue(MockResponse().setBody("restart"))
        var bytes = ""
        val result = backend().stream(AudioDownloadRequest(ref, 5, "old")) { bytes += it.decodeToString() }
        assertEquals(200, result.statusCode)
        assertEquals("restart", bytes)
    }

    @Test fun `malformed or inconsistent ranges fail before callbacks and bytes`() = runBlocking {
        for (range in listOf("bad", "bytes 4-9/10", "bytes 5-4/10", "bytes 5-10/10", "bytes 5-9/999999999999999999999999", "bytes 5-8/10")) {
            enqueuePlexAlbum(server)
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", range).setBody("56789"))
            var observed = false
            assertThrows(RemoteProtocolException::class.java) {
                runBlocking { backend().stream(AudioDownloadRequest(ref, 5, null), { observed = true }) { observed = true } }
            }
            assertFalse(observed)
        }
    }

    @Test fun `media redirects never send server credentials to another origin`() = runBlocking {
        val other = MockWebServer().apply { start() }
        try {
            enqueuePlexAlbum(server)
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/steal")))
            assertThrows(RemoteSecurityException::class.java) { runBlocking { backend().stream(AudioDownloadRequest(ref, 0, null)) {} } }
            assertEquals(0, other.requestCount)
        } finally { other.shutdown() }
    }

    @Test fun `metadata authentication and permission failures use the same status categories`() = runBlocking {
        for (status in listOf(401, 403, 500)) {
            server.enqueue(MockResponse().setResponseCode(status))
            var observed = 0
            val response = backend().stream(AudioDownloadRequest(ref, 0, null), { observed = it.statusCode }) { fail("Error bytes must not reach storage") }
            assertEquals(status, response.statusCode)
            assertEquals(status, observed)
        }
    }

    @Test fun `same origin download redirects retain only the internally controlled query`() = runBlocking {
        enqueuePlexAlbum(server)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/library/parts/updated/file.m4b"))
        server.enqueue(MockResponse().setBody("fixture-original"))
        var bytes = ""
        backend().stream(AudioDownloadRequest(ref, 0, null)) { bytes += it.decodeToString() }
        assertEquals("fixture-original", bytes)
        server.takeRequest(); server.takeRequest()
        assertEquals("/library/parts/11/file.m4b?download=1", server.takeRequest().path)
        assertEquals("/library/parts/updated/file.m4b?download=1", server.takeRequest().path)
    }
}
