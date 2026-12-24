package app.storywire.data.remote

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes refreshes and applies exactly one authenticated retry. */
class TokenCoordinator(
    private val transport: RemoteAuthTransport,
    private val tokenStore: TokenStore,
) {
    private val refreshMutex = Mutex()
    @Volatile private var cachedPair: TokenPair? = null

    suspend fun login(username: String, password: String): AuthenticatedSession {
        require(username.isNotBlank()) { "Username must not be blank" }
        require(password.isNotEmpty()) { "Password must not be empty" }
        return transport.login(username, password).also {
            tokenStore.write(it.tokens)
            cachedPair = it.tokens
        }
    }

    suspend fun authorizedRequest(request: RemoteRequest): RemoteResponse {
        var initial = tokenStore.read() ?: throw NotAuthenticatedException()
        cachedPair = initial
        if (initial.expiresSoon()) {
            initial = refresh(initial)
        }
        val response = transport.execute(request, initial.accessToken)
        if (response.statusCode != 401 || !request.replayable) return response

        val current = refresh(initial)

        return transport.execute(request, current.accessToken)
    }

    suspend fun authorizedStream(
        request: RemoteRequest,
        headers: Map<String, String> = emptyMap(),
        onResponse: suspend (RemoteStreamResponse) -> Unit = {},
        sink: suspend (ByteArray) -> Unit,
    ): RemoteStreamResponse {
        val streamingTransport = transport as? RemoteStreamingTransport
            ?: throw IllegalStateException("Remote transport does not support streaming")
        var initial = tokenStore.read() ?: throw NotAuthenticatedException()
        cachedPair = initial
        if (initial.expiresSoon()) initial = refresh(initial)
        val response = streamingTransport.stream(request, initial.accessToken, headers, onResponse, sink)
        if (response.statusCode != 401 || !request.replayable) return response
        val current = refresh(initial)
        return streamingTransport.stream(request, current.accessToken, headers, onResponse, sink)
    }

    private suspend fun refresh(observed: TokenPair): TokenPair = refreshMutex.withLock {
            val latest = tokenStore.read() ?: throw NotAuthenticatedException()
            if (latest.accessToken != observed.accessToken) {
                latest
            } else {
                // TokenStore.write is reached only after a complete refresh
                // response, so a failed/partial refresh preserves old tokens.
                transport.refresh(latest.refreshToken).also {
                    tokenStore.write(it)
                    cachedPair = it
                }
            }
    }

    private fun TokenPair.expiresSoon(nowMs: Long = System.currentTimeMillis()): Boolean =
        accessTokenExpiresAtMs?.let { it <= nowMs + EXPIRY_SKEW_MS } == true

    private companion object {
        const val EXPIRY_SKEW_MS = 30_000L
    }

    suspend fun disconnect() {
        val current = tokenStore.read()
        try {
            if (current != null) transport.logout(current.refreshToken)
        } finally {
            tokenStore.clear()
            cachedPair = null
        }
    }

    internal fun accessTokenSnapshot(): String? = cachedPair?.accessToken
}
