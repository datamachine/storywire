package app.storywire.data.remote

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class TokenCoordinatorTest {
    @Test
    fun `concurrent expired requests share one refresh and use rotated pair`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("old-access", "old-refresh"))
        val transport = FakeAuthTransport().apply {
            refreshResult = TokenPair("new-access", "new-refresh")
        }
        val coordinator = TokenCoordinator(transport, store)

        val responses = coroutineScope {
            (0 until 8).map {
                async {
                    coordinator.authorizedRequest(RemoteRequest.get("me"))
                }
            }.awaitAll()
        }

        assertTrue(responses.all { it.statusCode == 200 })
        assertEquals(1, transport.refreshCalls.get())
        assertEquals("new-access", store.read()!!.accessToken)
        assertEquals("new-refresh", store.read()!!.refreshToken)
    }

    @Test
    fun `near expiry token is refreshed before request`() = runBlocking {
        val store = InMemoryTokenStore(
            TokenPair("expiring-access", "old-refresh", System.currentTimeMillis() + 1_000L),
        )
        val transport = FakeAuthTransport().apply {
            refreshResult = TokenPair("fresh-access", "fresh-refresh")
        }
        val coordinator = TokenCoordinator(transport, store)

        val response = coordinator.authorizedRequest(RemoteRequest.get("me"))

        assertEquals(200, response.statusCode)
        assertEquals(1, transport.refreshCalls.get())
        assertEquals("fresh-access", transport.lastAccessToken)
    }

    @Test
    fun `a second unauthorized response stops after one retry`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("access", "refresh"))
        val transport = FakeAuthTransport(alwaysUnauthorized = true)
        val coordinator = TokenCoordinator(transport, store)

        val response = coordinator.authorizedRequest(RemoteRequest.get("me"))

        assertEquals(401, response.statusCode)
        assertEquals(2, transport.executeCalls.get())
        assertEquals(1, transport.refreshCalls.get())
    }

    @Test
    fun `forbidden response never refreshes`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("access", "refresh"))
        val transport = FakeAuthTransport(statusCode = 403)
        val coordinator = TokenCoordinator(transport, store)

        assertEquals(403, coordinator.authorizedRequest(RemoteRequest.get("me")).statusCode)
        assertEquals(0, transport.refreshCalls.get())
        assertEquals(1, transport.executeCalls.get())
    }

    @Test
    fun `refresh failure preserves the previous pair`() = runBlocking {
        val previous = TokenPair("old-access", "old-refresh")
        val store = InMemoryTokenStore(previous)
        val transport = FakeAuthTransport().apply {
            refreshFailure = IOException("simulated timeout")
        }
        val coordinator = TokenCoordinator(transport, store)

        assertThrows(IOException::class.java) {
            runBlocking { coordinator.authorizedRequest(RemoteRequest.get("me")) }
        }
        assertEquals("old-access", store.read()!!.accessToken)
        assertEquals("old-refresh", store.read()!!.refreshToken)
    }

    @Test
    fun `uncertain non replayable requests are never retried or refreshed`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("access", "refresh"))
        val transport = FakeAuthTransport(statusCode = 401)
        val coordinator = TokenCoordinator(transport, store)

        val request = RemoteRequest.post("items", "item-1", "play", body = "{}", replayable = false)
        assertEquals(401, coordinator.authorizedRequest(request).statusCode)
        assertEquals(1, transport.executeCalls.get())
        assertEquals(0, transport.refreshCalls.get())
    }

    @Test
    fun `login writes tokens and token string is redacted`() = runBlocking {
        val store = InMemoryTokenStore()
        val transport = FakeAuthTransport().apply {
            loginResult = AuthenticatedSession(
                userId = "user-1",
                username = "reader",
                tokens = TokenPair("access-secret", "refresh-secret"),
            )
        }
        val coordinator = TokenCoordinator(transport, store)

        val session = coordinator.login("reader", "password")

        assertEquals("user-1", session.userId)
        assertEquals("access-secret", store.read()!!.accessToken)
        assertFalse(session.tokens.toString().contains("access-secret"))
        assertFalse(session.tokens.toString().contains("refresh-secret"))
    }

    @Test
    fun `disconnect clears credentials even when logout fails`() = runBlocking {
        val store = InMemoryTokenStore(TokenPair("access", "refresh"))
        val transport = FakeAuthTransport().apply { logoutFailure = IOException("offline") }
        val coordinator = TokenCoordinator(transport, store)

        assertThrows(IOException::class.java) { runBlocking { coordinator.disconnect() } }
        assertEquals(null, store.read())
    }

    private class InMemoryTokenStore(initial: TokenPair? = null) : TokenStore {
        private var pair = initial

        override suspend fun read(): TokenPair? = pair
        override suspend fun write(pair: TokenPair) { this.pair = pair }
        override suspend fun clear() { pair = null }
    }

    private class FakeAuthTransport(
        private val statusCode: Int = 200,
        private val alwaysUnauthorized: Boolean = false,
    ) : RemoteAuthTransport {
        val executeCalls = AtomicInteger()
        val refreshCalls = AtomicInteger()
        var refreshResult = TokenPair("refreshed-access", "refreshed-refresh")
        var refreshFailure: IOException? = null
        var logoutFailure: IOException? = null
        var loginResult = AuthenticatedSession("user", "reader", TokenPair("access", "refresh"))
        var lastAccessToken: String? = null

        override suspend fun login(username: String, password: String): AuthenticatedSession = loginResult

        override suspend fun refresh(refreshToken: String): TokenPair {
            refreshCalls.incrementAndGet()
            refreshFailure?.let { throw it }
            delay(20)
            return refreshResult
        }

        override suspend fun logout(refreshToken: String) {
            logoutFailure?.let { throw it }
        }

        override suspend fun execute(request: RemoteRequest, accessToken: String): RemoteResponse {
            executeCalls.incrementAndGet()
            lastAccessToken = accessToken
            return when {
                alwaysUnauthorized -> RemoteResponse(401)
                accessToken == "old-access" -> RemoteResponse(401)
                else -> RemoteResponse(statusCode)
            }
        }
    }
}
