package app.storywire.data.remote

import app.storywire.model.source.SourceAccount
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Opt-in integration test. Credentials come from the environment and are never persisted. */
class AudiobookshelfLiveTest {
    @Test
    fun loginBrowseResolveRangeRefreshAndLogout() = runBlocking {
        val endpoint = System.getenv("ABS_TEST_URL")
        assumeTrue("Set ABS_TEST_URL to run against a live test server", !endpoint.isNullOrBlank())
        val address = ServerAddress.parse(checkNotNull(endpoint))
        val client = AudiobookshelfClient(address, System.getenv("ABS_TEST_ALLOW_HTTP") == "true")
        val store = MemoryStore()
        val coordinator = TokenCoordinator(client, store)
        val login = coordinator.login(
            checkNotNull(System.getenv("ABS_TEST_USERNAME")),
            checkNotNull(System.getenv("ABS_TEST_PASSWORD")),
        )
        try {
            val account = SourceAccount("live-verification", login.userId)
            val source = AudiobookshelfSource(coordinator, account)
            assertEquals(200, coordinator.authorizedRequest(RemoteRequest.get("me")).statusCode)
            val libraries = source.libraries()
            assertTrue("Test account needs an audiobook library", libraries.isNotEmpty())
            val page = source.books(libraries.first().id, 0)
            assertTrue("Test library needs an audiobook", page.items.isNotEmpty())
            page.nextPage?.let { assertTrue(source.books(libraries.first().id, it).items.isNotEmpty()) }
            val book = source.book(page.items.first().ref)
            assertTrue(book.parts.isNotEmpty())
            assertTrue(book.totalDurationMs > 0)
            val resolver = AudiobookshelfPlaybackResolver(coordinator, address, account, clientVersion = "live-test")
            val session = resolver.openBook(checkNotNull(book.sourceRef))
            try {
                assertEquals(book.parts.size, session.parts.size)
                val track = session.parts.first()
                assertTrue(address.allows(track.uri))
                val http = OkHttpClient.Builder().followRedirects(false)
                    .callTimeout(30, TimeUnit.SECONDS).build()
                val request = Request.Builder().url(track.uri)
                    .header("Authorization", "Bearer " + checkNotNull(store.pair).accessToken)
                    .header("Range", "bytes=0-1023").build()
                http.newCall(request).execute().use { response ->
                    assertEquals(206, response.code)
                    assertEquals(1024, checkNotNull(response.body).bytes().size)
                }
                var streamedStatus: Int? = null
                var streamedBytes = 0
                try {
                    AudiobookshelfDownloadTransport(coordinator, address, account, source::book).stream(
                        AudioDownloadRequest(track.ref, offsetBytes = 1L, ifRange = null),
                        onResponse = { streamedStatus = it.statusCode },
                        sink = {
                            streamedBytes += it.size
                            throw StopAfterProbeChunkException()
                        },
                    )
                    fail("The live stream probe should stop after the first chunk")
                } catch (_: StopAfterProbeChunkException) {
                    // The transport closed the response after the probe sink cancelled it.
                }
                assertEquals(206, streamedStatus)
                assertTrue(streamedBytes > 0)
            } finally {
                resolver.closeSession(session.id)
            }
            store.write(client.refresh(checkNotNull(store.pair).refreshToken))
            assertEquals(200, coordinator.authorizedRequest(RemoteRequest.get("me")).statusCode)
        } finally {
            coordinator.disconnect()
        }
        assertNull(store.pair)
    }

    private class MemoryStore : TokenStore {
        var pair: TokenPair? = null
        override suspend fun read() = pair
        override suspend fun write(pair: TokenPair) { this.pair = pair }
        override suspend fun clear() { pair = null }
    }

    private class StopAfterProbeChunkException : RuntimeException()
}
