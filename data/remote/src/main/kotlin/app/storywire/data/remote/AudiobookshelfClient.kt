package app.storywire.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class AudiobookshelfClient(
    private val address: ServerAddress,
    cleartextAcknowledged: Boolean,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) : RemoteAuthTransport, RemoteStreamingTransport {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        address.requireCleartextAcknowledgement(cleartextAcknowledged)
    }

    override suspend fun login(username: String, password: String): AuthenticatedSession {
        val body = json.encodeToString(LoginRequest(username, password))
        val response = executeUnauthenticated(
            RemoteRequest.post("login", body = body, replayable = false),
            headerName = "x-return-tokens",
            headerValue = "true",
        )
        val envelope = decodeEnvelope(response, "login")
        val user = envelope.user ?: throw RemoteProtocolException("Audiobookshelf login response was missing a user")
        val accessToken = user.accessToken ?: throw RemoteProtocolException("Audiobookshelf login response was missing an access token")
        val refreshToken = user.refreshToken ?: throw RemoteProtocolException("Audiobookshelf login response was missing a refresh token")
        val userId = user.id ?: user.legacyId ?: throw RemoteProtocolException("Audiobookshelf login response was missing a user id")
        val tokens = TokenPair(accessToken, refreshToken, decodeExpiry(accessToken))
        return AuthenticatedSession(userId = userId, username = user.username ?: username, tokens = tokens)
    }

    override suspend fun refresh(refreshToken: String): TokenPair {
        require(refreshToken.isNotBlank()) { "Refresh token must not be blank" }
        val response = executeUnauthenticated(
            RemoteRequest.post("auth", "refresh", replayable = false),
            headerName = "x-refresh-token",
            headerValue = refreshToken,
        )
        val envelope = decodeEnvelope(response, "refresh")
        val user = envelope.user
        val accessToken = user?.accessToken ?: envelope.accessToken
            ?: throw RemoteProtocolException("Audiobookshelf refresh response was missing an access token")
        val rotatedRefreshToken = user?.refreshToken ?: envelope.refreshToken ?: refreshToken
        return TokenPair(accessToken, rotatedRefreshToken, decodeExpiry(accessToken))
    }

    override suspend fun logout(refreshToken: String) {
        require(refreshToken.isNotBlank()) { "Refresh token must not be blank" }
        val response = executeUnauthenticated(
            RemoteRequest.post("logout", replayable = false),
            headerName = "x-refresh-token",
            headerValue = refreshToken,
        )
        if (response.statusCode !in 200..299) {
            throw RemoteHttpException(response.statusCode, "logout")
        }
    }

    override suspend fun execute(request: RemoteRequest, accessToken: String): RemoteResponse {
        require(accessToken.isNotBlank()) { "Access token must not be blank" }
        return executeInternal(request.copy(path = listOf("api") + request.path), accessToken)
    }

    override suspend fun stream(
        request: RemoteRequest,
        accessToken: String,
        headers: Map<String, String>,
        onResponse: suspend (RemoteStreamResponse) -> Unit,
        sink: suspend (ByteArray) -> Unit,
    ): RemoteStreamResponse = withContext(Dispatchers.IO) {
        require(accessToken.isNotBlank()) { "Access token must not be blank" }
        var url = buildUrl(request.copy(path = listOf("api") + request.path))
        var redirectHops = 0
        while (true) {
            val httpRequest = buildRequest(request, url, accessToken, null, null).newBuilder().apply {
                headers.forEach { (name, value) -> header(name, value) }
                header("Accept", "application/octet-stream")
            }.build()
            val response = httpClient.newCall(httpRequest).execute()
            val location = response.header("Location")
            if (response.code in 300..399 && location != null) {
                try {
                    val redirected = response.request.url.resolve(location)?.toString()
                    if (redirected == null || !address.allows(redirected)) {
                        throw RemoteSecurityException("Audiobookshelf redirect left the configured endpoint")
                    }
                    if (!request.replayable || redirectHops >= ServerAddress.MAX_REDIRECT_HOPS) {
                        throw RemoteSecurityException("Audiobookshelf redirect limit reached")
                    }
                    url = redirected.toHttpUrl()
                    redirectHops++
                } finally {
                    response.close()
                }
                continue
            }

            val responseHeaders = response.headers.toMultimap()
                .mapValues { (_, values) -> values.lastOrNull().orEmpty() }
            val streamResponse = RemoteStreamResponse(response.code, responseHeaders)
            onResponse(streamResponse)
            if (response.code !in 200..299) {
                response.close()
                return@withContext streamResponse
            }
            try {
                val source = response.body?.source() ?: return@withContext streamResponse
                val buffer = ByteArray(STREAM_CHUNK_BYTES)
                while (true) {
                    val read = source.read(buffer)
                    if (read == -1) break
                    sink(buffer.copyOf(read))
                }
                return@withContext streamResponse
            } finally {
                response.close()
            }
        }
        error("Audiobookshelf streaming loop exited unexpectedly")
    }

    private suspend fun executeUnauthenticated(
        request: RemoteRequest,
        headerName: String,
        headerValue: String,
    ): RemoteResponse = executeInternal(request, accessToken = null, headerName, headerValue)

    private suspend fun executeInternal(
        request: RemoteRequest,
        accessToken: String?,
        headerName: String? = null,
        headerValue: String? = null,
    ): RemoteResponse = withContext(Dispatchers.IO) {
        var url = buildUrl(request)
        var redirectHops = 0
        var result: RemoteResponse? = null
        while (result == null) {
            val httpRequest = buildRequest(request, url, accessToken, headerName, headerValue)
            val response = httpClient.newCall(httpRequest).execute()
            try {
                val bytes = readBoundedBody(response.body)
                val body = bytes?.let { String(it, StandardCharsets.UTF_8) }.orEmpty()
                val headers = response.headers.toMultimap().mapValues { (_, values) -> values.lastOrNull().orEmpty() }
                val location = response.header("Location")
                if (response.code in 300..399 && location != null) {
                    val redirected = response.request.url.resolve(location)?.toString()
                    if (redirected == null || !address.allows(redirected)) {
                        throw RemoteSecurityException("Audiobookshelf redirect left the configured endpoint")
                    }
                    if (!request.replayable || redirectHops >= ServerAddress.MAX_REDIRECT_HOPS) {
                        throw RemoteSecurityException("Audiobookshelf redirect limit reached")
                    }
                    url = redirected.toHttpUrl()
                    redirectHops++
                    continue
                }
                result = RemoteResponse(response.code, body, headers, bytes)
            } finally {
                response.close()
            }
        }
        checkNotNull(result)
    }

    private fun readBoundedBody(body: okhttp3.ResponseBody?): ByteArray? {
        if (body == null) return null
        if (body.contentLength() > MAX_RESPONSE_BYTES) {
            throw RemoteProtocolException("Audiobookshelf response was too large")
        }
        val source = body.source()
        val buffer = Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, 16 * 1024L)
            if (read == -1L) break
            total += read
            if (total > MAX_RESPONSE_BYTES) {
                throw RemoteProtocolException("Audiobookshelf response was too large")
            }
        }
        return buffer.readByteArray()
    }

    private fun buildUrl(request: RemoteRequest): HttpUrl {
        val builder = address.baseUrl.toHttpUrl().newBuilder()
        request.path.forEach(builder::addPathSegment)
        request.query.forEach { (name, value) -> builder.addQueryParameter(name, value) }
        return builder.build()
    }

    private fun buildRequest(
        request: RemoteRequest,
        url: HttpUrl,
        accessToken: String?,
        headerName: String?,
        headerValue: String?,
    ): Request {
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json")
        if (accessToken != null) builder.header("Authorization", "Bearer $accessToken")
        if (headerName != null && headerValue != null) builder.header(headerName, headerValue)
        return when (request.method) {
            RemoteMethod.GET -> builder.get().build()
            RemoteMethod.POST -> builder
                .post((request.body ?: "").toRequestBody(JSON_MEDIA_TYPE))
                .header("Content-Type", JSON_MEDIA_TYPE.toString())
                .build()
            RemoteMethod.PATCH -> builder
                .patch((request.body ?: "").toRequestBody(JSON_MEDIA_TYPE))
                .header("Content-Type", JSON_MEDIA_TYPE.toString())
                .build()
        }
    }

    private fun decodeEnvelope(response: RemoteResponse, operation: String): TokenEnvelope {
        if (response.statusCode !in 200..299) throw RemoteHttpException(response.statusCode, operation)
        val contentType = response.headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value.orEmpty()
        if (contentType.startsWith("text/html", ignoreCase = true) || response.body.trimStart().startsWith('<')) {
            throw RemoteProtocolException("Audiobookshelf $operation returned an HTML challenge")
        }
        return try {
            json.decodeFromString<TokenEnvelope>(response.body)
        } catch (error: SerializationException) {
            throw RemoteProtocolException("Audiobookshelf $operation returned malformed JSON", error)
        } catch (error: IllegalArgumentException) {
            throw RemoteProtocolException("Audiobookshelf $operation returned malformed JSON", error)
        }
    }

    private fun decodeExpiry(accessToken: String): Long? = runCatching {
        val payload = accessToken.split('.').getOrNull(1) ?: return null
        val decoded = payload.decodeBase64()?.utf8() ?: return null
        val jsonObject = json.decodeFromString<JsonObject>(decoded)
        jsonObject["exp"]?.jsonPrimitive?.longOrNull?.times(1_000L)
    }.getOrNull()

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        private const val STREAM_CHUNK_BYTES = 64 * 1024

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

@Serializable
private data class LoginRequest(
    val username: String,
    val password: String,
)

@Serializable
private data class TokenEnvelope(
    val user: TokenUser? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
)

@Serializable
private data class TokenUser(
    @SerialName("_id") val legacyId: String? = null,
    val id: String? = null,
    val username: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
)
