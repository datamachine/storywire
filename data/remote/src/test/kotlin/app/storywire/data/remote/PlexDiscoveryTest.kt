package app.storywire.data.remote

import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceLibrary
import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexDiscoveryTest {
    private val local = PlexServerConnection("https://lan.example/", local = true, relay = false)
    private val remote = PlexServerConnection("https://wan.example/", local = false, relay = false)
    private val relay = PlexServerConnection("https://relay.example/", local = false, relay = true)
    private val libraries = listOf(SourceLibrary("7", "Audiobooks"))

    @Test
    fun stalledLocalRequestIsCancelledWhenRemoteLibrariesArrive() = runBlocking {
        var cancelled = false
        val result = withTimeout(3000) {
            selectPlexConnection(listOf(local, remote, relay)) { address ->
                if (address.baseUrl == local.uri) {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                }
                libraries
            }
        }
        assertTrue(cancelled)
        assertEquals(PlexDiscovery(remote.uri, libraries), result)
    }

    @Test
    fun invalidDirectResponseFallsBackToSecureRelayWithServerToken() = runBlocking {
        val requests = mutableListOf<okhttp3.Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val body = if (request.url.host == "wan.example") "{}" else plexFixture("music-sections.json")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val result = discoverLibraries(listOf(remote, relay), "server-secret", "device", client)
        assertEquals(relay.uri, result.address)
        assertTrue(result.libraries.isNotEmpty())
        assertEquals(listOf("wan.example", "relay.example"), requests.map { it.url.host })
        requests.forEach {
            assertEquals("/library/sections", it.url.encodedPath)
            assertEquals("server-secret", it.header("X-Plex-Token"))
            assertFalse(it.url.toString().contains("server-secret"))
        }
    }

    @Test
    fun relayOnlyServerRemainsSelectableAndCleartextIsExcluded() {
        val server = PlexServerResource(
            "Home", "machine", "server-secret", owned = true,
            connections = listOf(local.copy(uri = "http://lan.example/"), relay, relay),
        )
        assertEquals(listOf(relay), server.secureConnections)
    }

    @Test
    fun reconnectCanUseSavedAlternativesAfterNetworkChanges() = runBlocking {
        val config = RemoteConnectionConfig(
            connectionId = "home", provider = RemoteProvider.PLEX, displayName = "Home",
            address = remote.uri, userId = "reader", credentialRef = "credential:home",
            serverIdentity = "machine", plexConnections = listOf(local, remote, relay),
        )
        val encoded = RemoteConfigurationCodec.encode(RemoteConfiguration(connections = listOf(config)))
        val restored = RemoteConfigurationCodec.decode(encoded).connections.single()
        assertEquals(config, restored)
        val result = selectPlexConnection(restored.plexConnections) { address ->
            assertEquals(local.uri, address.baseUrl)
            emptyList()
        }
        assertEquals(local.uri, result.address)
        assertTrue(result.libraries.isEmpty())
    }

    @Test
    fun discoveryFailsWhenAllRoutesFail() {
        assertThrows(IOException::class.java) {
            runBlocking {
                selectPlexConnection(listOf(local, remote)) { throw IOException("Unreachable") }
            }
        }
    }
}
