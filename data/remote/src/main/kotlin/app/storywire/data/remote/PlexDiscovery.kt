package app.storywire.data.remote

import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceLibrary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

data class PlexDiscovery(val address: String, val libraries: List<SourceLibrary>)

val PlexServerResource.secureConnections: List<PlexServerConnection>
    get() = connections.filterNot { ServerAddress.parse(it.uri).isCleartext }
        .sortedWith(compareBy({ it.relay }, { !it.local }))
        .distinctBy { it.uri }

suspend fun PlexServerResource.discoverLibraries(clientIdentifier: String): PlexDiscovery =
    discoverLibraries(secureConnections, accessToken, clientIdentifier)

suspend fun RemoteConnectionConfig.discoverPlexLibraries(
    credential: ProviderCredential?,
    clientIdentifier: String,
): PlexDiscovery {
    require(provider == RemoteProvider.PLEX)
    val token = credential as? PlexAccessTokenCredential
        ?: error("Plex credentials are unavailable")
    val candidates = plexConnections.ifEmpty {
        listOf(PlexServerConnection(address, local = false, relay = false))
    }
    return discoverLibraries(candidates, token.accessToken, clientIdentifier)
}

internal suspend fun discoverLibraries(
    candidates: List<PlexServerConnection>,
    serverToken: String,
    clientIdentifier: String,
    httpClient: OkHttpClient = OkHttpClient(),
): PlexDiscovery = selectPlexConnection(candidates) { address ->
    val client = PlexServerClient(address, serverToken, clientIdentifier, httpClient = httpClient)
    PlexMapper().mapLibraries(client.libraries())
}

// Give local and direct routes a head start without waiting for unreachable LAN addresses to time out.
internal suspend fun selectPlexConnection(
    candidates: List<PlexServerConnection>,
    probe: suspend (ServerAddress) -> List<SourceLibrary>,
): PlexDiscovery = coroutineScope {
    val hasLocal = candidates.any { it.local && !it.relay }
    val hasDirect = candidates.any { !it.relay }
    val jobs = candidates.map { candidate ->
        async {
            when {
                candidate.relay && hasDirect -> delay(1500)
                !candidate.local && hasLocal -> delay(300)
            }
            try {
                val address = ServerAddress.parse(candidate.uri)
                address.requireCleartextAcknowledgement(false)
                val libraries = withTimeoutOrNull(10_000) { probe(address) }
                    ?: throw IOException("Plex library discovery timed out")
                Result.success(PlexDiscovery(address.baseUrl, libraries))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }.toMutableList()
    var failure: Throwable = IOException("No secure Plex connection available")
    while (jobs.isNotEmpty()) {
        val index = select<Int> {
            jobs.forEachIndexed { index, job -> job.onAwait { index } }
        }
        val result = jobs.removeAt(index).await()
        result.getOrNull()?.let { discovery ->
            jobs.forEach { it.cancel() }
            return@coroutineScope discovery
        }
        failure = result.exceptionOrNull() ?: failure
    }
    throw failure
}
