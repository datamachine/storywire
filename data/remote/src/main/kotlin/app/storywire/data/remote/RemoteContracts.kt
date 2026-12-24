package app.storywire.data.remote

import java.io.IOException

/** Credentials kept private to the remote/auth layer. */
class TokenPair internal constructor(
    val accessToken: String,
    val refreshToken: String,
    val accessTokenExpiresAtMs: Long? = null,
) {
    init {
        require(accessToken.isNotBlank()) { "Access token must not be blank" }
        require(refreshToken.isNotBlank()) { "Refresh token must not be blank" }
    }

    override fun toString(): String = "TokenPair(accessToken=<redacted>, refreshToken=<redacted>)"
}

data class AuthenticatedSession(
    val userId: String,
    val username: String?,
    val tokens: TokenPair,
)

interface TokenStore {
    suspend fun read(): TokenPair?
    suspend fun write(pair: TokenPair)
    suspend fun clear()
}

interface RemoteAuthTransport {
    suspend fun login(username: String, password: String): AuthenticatedSession
    suspend fun refresh(refreshToken: String): TokenPair
    suspend fun logout(refreshToken: String)
    suspend fun execute(request: RemoteRequest, accessToken: String): RemoteResponse
}

data class RemoteStreamResponse(
    val statusCode: Int,
    val headers: Map<String, String> = emptyMap(),
)

interface RemoteStreamingTransport {
    suspend fun stream(
        request: RemoteRequest,
        accessToken: String,
        headers: Map<String, String> = emptyMap(),
        onResponse: suspend (RemoteStreamResponse) -> Unit = {},
        sink: suspend (ByteArray) -> Unit,
    ): RemoteStreamResponse
}

enum class RemoteMethod {
    GET,
    POST,
    PATCH,
}

data class RemoteRequest(
    val method: RemoteMethod,
    val path: List<String>,
    val query: Map<String, String> = emptyMap(),
    val body: String? = null,
    val replayable: Boolean = method == RemoteMethod.GET,
) {
    init {
        require(path.isNotEmpty()) { "Remote request path must not be empty" }
        require(path.none { it.isEmpty() || it == "." || it == ".." }) {
            "Remote request path contains an invalid segment"
        }
    }

    companion object {
        fun get(vararg path: String, query: Map<String, String> = emptyMap()): RemoteRequest =
            RemoteRequest(RemoteMethod.GET, path.toList(), query = query, replayable = true)

        fun post(
            vararg path: String,
            body: String? = null,
            replayable: Boolean = false,
            query: Map<String, String> = emptyMap(),
        ): RemoteRequest = RemoteRequest(
            method = RemoteMethod.POST,
            path = path.toList(),
            query = query,
            body = body,
            replayable = replayable,
        )

        fun patch(
            vararg path: String,
            body: String? = null,
            replayable: Boolean = true,
            query: Map<String, String> = emptyMap(),
        ): RemoteRequest = RemoteRequest(
            method = RemoteMethod.PATCH,
            path = path.toList(),
            query = query,
            body = body,
            replayable = replayable,
        )
    }
}

data class RemoteResponse(
    val statusCode: Int,
    val body: String = "",
    val headers: Map<String, String> = emptyMap(),
    /** Present for bounded binary endpoints such as authenticated cover art. */
    val bodyBytes: ByteArray? = null,
)

class NotAuthenticatedException : IOException("Audiobookshelf authentication is required")

class RemoteHttpException(val statusCode: Int, endpoint: String, provider: String = "Audiobookshelf") :
    IOException("$provider request failed ($statusCode) at $endpoint")

open class RemoteProtocolException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

class RemoteSecurityException(message: String) : IOException(message)

class RemoteUnsupportedPlaybackException(message: String) : RemoteProtocolException(message)
