package app.storywire.player.di

import app.storywire.data.remote.RemoteConnectionConfig
import app.storywire.model.source.RemoteProvider
import app.storywire.model.source.SourceLibrary

enum class RemoteConnectionAuthState { CONNECTED, NEEDS_SIGN_IN, ERROR }

/** Missing credentials make one source ineligible without hiding its cached state. */
internal fun restoreAuthState(hasCredential: Boolean): RemoteConnectionAuthState =
    if (hasCredential) RemoteConnectionAuthState.CONNECTED else RemoteConnectionAuthState.NEEDS_SIGN_IN

data class RemoteConnectionStatus(
    val config: RemoteConnectionConfig,
    val authState: RemoteConnectionAuthState,
    val lastError: String? = null,
    val discoveredLibraries: List<SourceLibrary> = emptyList(),
)

data class RemoteConnectionState(
    val connections: List<RemoteConnectionStatus> = emptyList(),
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
) {
    val isConnected: Boolean get() = connections.any { it.authState == RemoteConnectionAuthState.CONNECTED }
}

/** Safe to show in offline-transfer recovery errors; it is never endpoint or credential data. */
internal fun RemoteConnectionConfig?.downloadSourceLabel(): String = when (val config = this) {
    null -> "Remote source"
    else -> config.displayName.takeIf(String::isNotBlank) ?: when (config.provider) {
        RemoteProvider.AUDIOBOOKSHELF -> "Audiobookshelf"
        RemoteProvider.PLEX -> "Plex"
    }
}

/** Only preselect an unambiguous audiobook library on the first connection. */
internal fun initialPlexLibrary(existing: Boolean, libraries: List<SourceLibrary>): SourceLibrary? =
    if (existing) null else libraries.singleOrNull {
        it.name.replace(" ", "").equals("audiobooks", ignoreCase = true)
    }
