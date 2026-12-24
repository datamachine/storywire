package app.storywire.data.remote

import android.net.Uri
import app.storywire.model.Book
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import app.storywire.playback.RemotePlaybackResolver

/** Account-bound provider capabilities used by source routing. */
interface RemoteSourceAdapter {
    val provider: RemoteProvider
    val account: SourceAccount

    suspend fun libraries(): List<SourceLibrary>
    suspend fun books(libraryId: String, page: Int): SourcePage
    suspend fun book(ref: SourceBookRef): Book
    suspend fun cover(ref: SourceBookRef): Uri?

    val playbackResolver: RemotePlaybackResolver
    val downloadBackend: RemoteDownloadBackend
    val progressSync: RemoteProgressSync? get() = null
}

/** Provider construction boundary: credential decoding stays inside data:remote. */
class RemoteAdapterEntry(
    val adapter: RemoteSourceAdapter,
    val clearArtwork: suspend (preservedRefs: Set<SourceBookRef>) -> Unit = {},
)

suspend fun createPlexAdapterEntry(
    context: android.content.Context,
    config: RemoteConnectionConfig,
    credentialStore: RemoteCredentialStore,
    clientIdentifier: String,
): RemoteAdapterEntry {
    require(config.provider == RemoteProvider.PLEX)
    val token = credentialStore.read(config.credentialRef) as? PlexAccessTokenCredential
        ?: error("Plex credentials are unavailable")
    val account = SourceAccount(config.connectionId, config.userId)
    val artwork = PlexArtworkCache(context)
    val source = PlexSource(
        PlexServerClient(ServerAddress.parse(config.address), token.accessToken, clientIdentifier, config.cleartextAcknowledged),
        account,
        artwork,
        enrichCatalog = true,
    )
    return RemoteAdapterEntry(source) { preservedRefs -> artwork.clearExcept(account, preservedRefs) }
}

/** Keeps Plex's credential representation inside data:remote while setup is owned by the app. */
suspend fun savePlexAccessToken(credentialStore: RemoteCredentialStore, credentialRef: String, accessToken: String) {
    credentialStore.write(credentialRef, PlexAccessTokenCredential(accessToken))
}
