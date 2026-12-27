package app.storywire.data.remote

import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Connection metadata which is safe to persist in DataStore. Credentials are
 * referenced by [credentialRef] and are stored separately in the keystore.
 *
 * [address] intentionally stays a serialized string. [ConnectionStore]
 * validates it before writing and consumers parse it only when opening a
 * provider session.
 */
@Serializable
data class RemoteConnectionConfig(
    val connectionId: String,
    val provider: RemoteProvider,
    val displayName: String,
    val address: String,
    val username: String? = null,
    val userId: String,
    val serverIdentity: String? = null,
    val credentialRef: String,
    val enabledLibraryIds: Set<String> = emptySet(),
    val cleartextAcknowledged: Boolean = false,
    val syncProgress: Boolean = false,
    val plexConnections: List<PlexServerConnection> = emptyList(),
)

/** The single versioned document persisted by [ConnectionStore]. */
@Serializable
data class RemoteConfiguration(
    val version: Int = CURRENT_VERSION,
    val connections: List<RemoteConnectionConfig> = emptyList(),
    val filter: RemoteBrowseFilter = RemoteBrowseFilter.All,
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

internal object RemoteConfigurationCodec {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
    }

    fun encode(configuration: RemoteConfiguration): String =
        json.encodeToString(RemoteConfiguration.serializer(), configuration)

    fun decode(encoded: String): RemoteConfiguration =
        json.decodeFromString(RemoteConfiguration.serializer(), encoded)

    fun decodeOrNull(encoded: String?): RemoteConfiguration? = encoded?.let {
        runCatching { decode(it) }.getOrNull()
    }
}

/** Credential availability is metadata only; it never removes connection configuration. */
enum class CredentialAvailability {
    READY,
    NEEDS_SIGN_IN,
}

fun RemoteConnectionConfig.credentialAvailability(credential: ProviderCredential?): CredentialAvailability = when {
    credential == null -> CredentialAvailability.NEEDS_SIGN_IN
    provider == RemoteProvider.AUDIOBOOKSHELF && credential !is AudiobookshelfCredential -> CredentialAvailability.NEEDS_SIGN_IN
    provider == RemoteProvider.PLEX && credential !is PlexAccessTokenCredential -> CredentialAvailability.NEEDS_SIGN_IN
    // An expired Audiobookshelf access token is still restorable: TokenCoordinator
    // uses its refresh token before the first request. Only a missing/invalid
    // credential can be classified without making a provider request here.
    else -> CredentialAvailability.READY
}
