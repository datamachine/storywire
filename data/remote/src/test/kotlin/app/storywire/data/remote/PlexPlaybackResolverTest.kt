package app.storywire.data.remote

import app.storywire.model.BookMath
import app.storywire.model.source.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PlexPlaybackResolverTest {
    private val server = MockWebServer().apply { start() }
    private val account = SourceAccount("plex", "user")
    private val ref = SourceBookRef(account, "music-one", "album-001")
    @After fun cleanup() { server.shutdown() }
    private fun resolver() = PlexSource(plexClient(server), account).playbackResolver

    @Test fun `direct parts retain stable identities order unknown durations and credential free routes`() = runBlocking {
        enqueuePlexAlbum(server)
        val parts = resolver().directParts(ref)
        assertEquals(listOf("part-track-1", "part-track-3", "part-track-2", "part-track-4"), parts.map { it.ref.audioFileId })
        assertEquals(BookMath.UNKNOWN_DURATION_MS, parts[1].durationMs)
        assertEquals(server.url("/library/parts/11/file.m4b").toString(), parts.first().uri)
        assertTrue(parts.all { !it.uri.contains("secret") && !it.uri.contains("transcode") })
    }

    @Test fun `selects supported alternate original and rejects unsupported layout`() = runBlocking {
        enqueuePlexAlbum(server, "album-alternate-media.json", transform = { it.replace("/audio\"", "/library/parts/2/file.m4b\"") })
        assertEquals("part-supported", resolver().directParts(ref.copy(itemId = "album-alt")).single().ref.audioFileId)
        enqueuePlexAlbum(server, "invalid-media.json")
        assertThrows(RemoteUnsupportedPlaybackException::class.java) { runBlocking { resolver().directParts(ref.copy(itemId = "album-invalid")) } }
        Unit
    }

    @Test fun `all media routes are validated before returning any parts`() = runBlocking {
        for (route in listOf("https://other.example/file.m4b", "//other.example/file.m4b", "/library/parts/%2e%2e/file.m4b", "/library/parts/11/file.m4b?X-Plex-Token=leaked", "/audio/:/transcode/universal/start.m4b")) {
            enqueuePlexAlbum(server, transform = { it.replace("/library/parts/11/file.m4b", route) })
            assertThrows(java.io.IOException::class.java) { runBlocking { resolver().directParts(ref) } }
        }
    }

    @Test fun `server supplied playback queries cannot expose credentials or control downloads`() = runBlocking {
        for (query in listOf("token=secret", "access_token=secret", "download=1", "arbitrary=value")) {
            enqueuePlexAlbum(server, transform = { it.replace("/library/parts/11/file.m4b", "/library/parts/11/file.m4b?$query") })
            assertThrows(RemoteSecurityException::class.java) { runBlocking { resolver().directParts(ref) } }
        }
    }
}
