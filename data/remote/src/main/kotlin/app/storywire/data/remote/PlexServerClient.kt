package app.storywire.data.remote

import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** A selected server endpoint and its server-specific token, never the account discovery token. */
class PlexServerClient(
    internal val address: ServerAddress,
    private val serverAccessToken: String,
    clientIdentifier: String,
    cleartextAcknowledged: Boolean = false,
    httpClient: OkHttpClient = OkHttpClient(),
) {
    init { require(serverAccessToken.isNotBlank()) }
    internal val http = PlexHttpClient(address, clientIdentifier, serverAccessToken, cleartextAcknowledged, httpClient)

    suspend fun libraries(): String = metadata(RemoteRequest.get("library", "sections"))

    suspend fun albums(sectionKey: String, offset: Int, size: Int): String {
        require(sectionKey.isNotBlank() && offset >= 0 && size > 0)
        return metadata(RemoteRequest.get("library", "sections", sectionKey, "all", query = mapOf(
            "type" to "9", "X-Plex-Container-Start" to offset.toString(), "X-Plex-Container-Size" to size.toString(),
        )))
    }

    suspend fun album(ratingKey: String): String = metadata(RemoteRequest.get("library", "metadata", ratingKey))

    suspend fun tracks(ratingKey: String, offset: Int, size: Int): String = metadata(RemoteRequest.get(
        "library", "metadata", ratingKey, "children", query = mapOf("X-Plex-Container-Start" to offset.toString(), "X-Plex-Container-Size" to size.toString()),
    ))

    internal suspend fun metadata(request: RemoteRequest): String = http.request(request).also { it.requirePlexSuccess("metadata") }.body

    internal fun route(path: String): String = http.route(path)

    internal fun mediaHeaders(url: String): Map<String, String> {
        http.route(url)
        return http.identityHeaders + ("X-Plex-Token" to serverAccessToken)
    }
}

/** Shared fixed-origin request engine. Automatic redirects are disabled even for injected clients. */
internal class PlexHttpClient(
    private val address: ServerAddress,
    clientIdentifier: String,
    private val token: String?,
    cleartextAcknowledged: Boolean,
    client: OkHttpClient,
    product: String = "Storywire",
) {
    internal val identityHeaders = mapOf(
        "X-Plex-Client-Identifier" to clientIdentifier,
        "X-Plex-Product" to product,
        "X-Plex-Device-Name" to product,
        "X-Plex-Device" to "Android",
        "X-Plex-Platform" to "Android",
    )

    // Whole originals may take hours. Bound stalled reads, not the total transfer lifetime.
    internal val client = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS).build()

    init {
        require(clientIdentifier.isNotBlank())
        address.requireCleartextAcknowledgement(cleartextAcknowledged)
    }

    fun route(path: String): String {
        if (path.startsWith("//") || path.contains('\\')) throw RemoteSecurityException("Plex route was unsafe")
        val url = try { address.resolveServerPath(path) } catch (_: IllegalArgumentException) {
            throw RemoteSecurityException("Plex route left the configured endpoint")
        }
        val parsed = url.toHttpUrl()
        if (parsed.fragment != null || parsed.query != null) {
            throw RemoteSecurityException("Plex route contained a query or fragment")
        }
        return url
    }

    suspend fun request(request: RemoteRequest, accessToken: String? = token): RemoteResponse {
        val url = address.baseUrl.toHttpUrl().newBuilder().apply {
            request.path.forEach(::addPathSegment)
        }.build().toString()
        return withResponse(url, request.method, accessToken, request.replayable, query = request.query) { response ->
            val body = response.body
            if ((body?.contentLength() ?: 0) > MAX_BODY_BYTES) throw RemoteProtocolException("Plex response too large")
            val bytes = body?.source()?.let { source ->
                if (source.request(MAX_BODY_BYTES + 1)) throw RemoteProtocolException("Plex response too large")
                source.readByteArray()
            }
            RemoteResponse(response.code, bytes?.decodeToString().orEmpty(), response.headerMap(), bytes)
        }
    }

    suspend fun <T> withResponse(
        url: String,
        method: RemoteMethod = RemoteMethod.GET,
        accessToken: String? = token,
        replayable: Boolean = true,
        headers: Map<String, String> = emptyMap(),
        query: Map<String, String> = emptyMap(),
        consume: suspend (Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        var next = route(url)
        var hops = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            // Validate every server-supplied route first; only callers may add protocol parameters.
            val requestUrl = next.toHttpUrl().newBuilder().apply {
                query.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            val request = Request.Builder().url(requestUrl).header("Accept", "application/json")
                .apply {
                    identityHeaders.forEach { (key, value) -> header(key, value) }
                    accessToken?.let { header("X-Plex-Token", it) }
                    headers.forEach { (key, value) -> header(key, value) }
                    if (method == RemoteMethod.POST) post(ByteArray(0).toRequestBody())
                }.build()
            val result = coroutineScope {
                val call = client.newCall(request)
                val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    call.awaitPlexResponse().use { response ->
                        val location = response.header("Location")
                        if (response.code in 300..399) {
                            if (location == null || !replayable || hops >= ServerAddress.MAX_REDIRECT_HOPS) {
                                throw RemoteSecurityException("Plex redirect was not permitted")
                            }
                            // Check unnormalized paths before OkHttp can normalize dot segments.
                            if (location.contains('\\') || location.contains(Regex("(?i)%2[ef]|%5c")) || location.substringBefore('?').split('/').any { it == "." || it == ".." }) {
                                throw RemoteSecurityException("Plex redirect path was unsafe")
                            }
                            next = route(response.request.url.resolve(location)?.toString() ?: throw RemoteSecurityException("Plex redirect was invalid"))
                            hops++
                            null
                        } else {
                            PlexConsumed(consume(response))
                        }
                    }
                } finally { cancellation.cancel() }
            }
            if (result != null) return@withContext result.value
        }
        @Suppress("UNREACHABLE_CODE") error("Plex request loop exited")
    }

    private companion object { const val MAX_BODY_BYTES = 5 * 1024 * 1024L }
}

private data class PlexConsumed<T>(val value: T)

private suspend fun Call.awaitPlexResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isCancelled) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, value, _ -> value.close() }
        }
    })
}

internal fun Response.headerMap(): Map<String, String> = headers.toMultimap().mapValues { it.value.last() }

internal fun RemoteResponse.requirePlexSuccess(endpoint: String) {
    if (statusCode !in 200..299) throw RemoteHttpException(statusCode, endpoint, "Plex")
}
