package app.storywire.data.remote

/** A credential record addressed by a connection-specific reference. */
interface RemoteCredentialStore {
    suspend fun read(ref: String): ProviderCredential?
    suspend fun write(ref: String, credential: ProviderCredential)
    suspend fun delete(ref: String)
}

/** Public boundary for provider-specific credential records. */
sealed interface ProviderCredential

/** Audiobookshelf's refreshable bearer-token pair. */
internal class AudiobookshelfCredential(val tokens: TokenPair) : ProviderCredential {
    override fun toString(): String = "AudiobookshelfCredential(tokens=<redacted>)"
}

/** Plex's long-lived access token. */
internal class PlexAccessTokenCredential(val accessToken: String) : ProviderCredential {
    init {
        require(accessToken.isNotBlank()) { "Plex access token must not be blank" }
    }

    override fun toString(): String = "PlexAccessTokenCredential(accessToken=<redacted>)"
}
