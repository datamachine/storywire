package app.storywire.data.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Browser ownership stays with the app; cancellation must cancel the polling coroutine. */
interface PlexAuthBrowser {
    fun open(linkUrl: String, onCancel: () -> Unit)
    fun cancel()
}

class PlexPin(val id: String, val code: String, val linkUrl: String, val expiresInSeconds: Int?) {
    override fun toString() = "PlexPin(id=$id, code=<redacted>, linkUrl=<redacted>)"
}

sealed interface PlexAuthorizationResult {
    data object Pending : PlexAuthorizationResult
    data object Expired : PlexAuthorizationResult
    class Authorized(val accountToken: String) : PlexAuthorizationResult {
        override fun toString() = "Authorized(accountToken=<redacted>)"
    }
}

class PlexServerResource(
    val name: String,
    val machineIdentifier: String,
    val accessToken: String,
    val owned: Boolean,
    val connections: List<PlexServerConnection>,
) {
    override fun toString() = "PlexServerResource(name=$name, machineIdentifier=$machineIdentifier, accessToken=<redacted>)"
}

data class PlexServerConnection(val uri: String, val local: Boolean, val relay: Boolean)

/** Traditional strong-PIN flow documented by Plex; the account token never visits server resources. */
class PlexAuthClient internal constructor(
    private val clientIdentifier: String,
    private val product: String = "Storywire",
    accountEndpoint: ServerAddress,
    cleartextAcknowledged: Boolean = false,
    httpClient: OkHttpClient = OkHttpClient(),
) {
    constructor(clientIdentifier: String, product: String = "Storywire") : this(
        clientIdentifier, product, ServerAddress.parse("https://plex.tv/"),
    )

    private val http = PlexHttpClient(accountEndpoint, clientIdentifier, null, cleartextAcknowledged, httpClient, product)
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun beginPin(): PlexPin {
        val response = http.request(RemoteRequest.post("api", "v2", "pins", query = mapOf("strong" to "true")))
        response.requirePlexSuccess("PIN creation")
        val dto = decodePin(response.body)
        val id = dto.id?.takeIf(String::isNotBlank) ?: throw RemoteProtocolException("Plex PIN has no id")
        val code = dto.code?.takeIf(String::isNotBlank) ?: throw RemoteProtocolException("Plex PIN has no code")
        val parameters = "https://app.plex.tv/".toHttpUrl().newBuilder()
            .addQueryParameter("clientID", clientIdentifier)
            .addQueryParameter("code", code)
            // Navigation only. Credentials are obtained exclusively through the PIN poll.
            .addQueryParameter("forwardUrl", "storywire://plex/return")
            .addQueryParameter("context[device][product]", product).build().encodedQuery
        return PlexPin(id, code, "https://app.plex.tv/auth#?$parameters", dto.expiresIn)
    }

    /** One cancellable poll; the app owns cadence and the overall authorization lifetime. */
    suspend fun pollPin(pinId: String): PlexAuthorizationResult {
        require(pinId.isNotBlank())
        val response = http.request(RemoteRequest.get("api", "v2", "pins", pinId))
        if (response.statusCode == 404 || response.statusCode == 410) return PlexAuthorizationResult.Expired
        response.requirePlexSuccess("PIN polling")
        val dto = decodePin(response.body)
        if (dto.id != pinId) throw RemoteProtocolException("Plex PIN identity changed")
        if (dto.expiresIn != null && dto.expiresIn <= 0) return PlexAuthorizationResult.Expired
        return dto.authToken?.takeIf(String::isNotBlank)?.let(PlexAuthorizationResult::Authorized)
            ?: PlexAuthorizationResult.Pending
    }

    suspend fun discoverServers(accountToken: String): List<PlexServerResource> {
        require(accountToken.isNotBlank())
        val response = http.request(RemoteRequest.get("api", "v2", "resources", query = mapOf("includeHttps" to "1", "includeRelay" to "1")), accountToken)
        response.requirePlexSuccess("server discovery")
        val resources = try { json.decodeFromString<List<PlexResourceDto>>(response.body) }
        catch (_: SerializationException) { throw RemoteProtocolException("Invalid Plex server resources") }
        return resources.filter { "server" in it.provides.split(',').map(String::trim) }.mapNotNull { dto ->
            val token = dto.accessToken?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val id = dto.clientIdentifier?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val connections = dto.connections.mapNotNull { connection ->
                val endpoint = runCatching { ServerAddress.parse(connection.uri) }.getOrNull() ?: return@mapNotNull null
                PlexServerConnection(endpoint.baseUrl, connection.local, connection.relay)
            }
            PlexServerResource(dto.name.orEmpty().ifBlank { id }, id, token, dto.owned, connections)
        }
    }

    private fun decodePin(body: String): PlexPinDto = try { json.decodeFromString(body) }
    catch (_: SerializationException) { throw RemoteProtocolException("Invalid Plex PIN response") }
}

@Serializable private data class PlexPinDto(
    @Serializable(with = PlexStringSerializer::class) val id: String? = null,
    val code: String? = null,
    val expiresIn: Int? = null,
    val authToken: String? = null,
)
@Serializable private data class PlexResourceDto(
    val name: String? = null,
    val clientIdentifier: String? = null,
    val accessToken: String? = null,
    val provides: String = "",
    val owned: Boolean = false,
    val connections: List<PlexConnectionDto> = emptyList(),
)
@Serializable private data class PlexConnectionDto(val uri: String = "", val local: Boolean = false, val relay: Boolean = false)
