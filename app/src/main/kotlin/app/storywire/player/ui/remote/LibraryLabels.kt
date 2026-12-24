package app.storywire.player.ui.remote

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Clear
import androidx.compose.runtime.key
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey

internal fun remoteLibraryFilterLabel(
    filter: RemoteBrowseFilter,
    connectionNames: Map<String, String> = emptyMap(),
    libraryNames: Map<RemoteLibraryKey, String> = emptyMap(),
): String = when (filter) {
    RemoteBrowseFilter.All -> "All libraries"
    is RemoteBrowseFilter.Connection -> connectionNames[filter.connectionId] ?: filter.connectionId
    is RemoteBrowseFilter.Library -> {
        val connection = connectionNames[filter.key.account.connectionId] ?: filter.key.account.connectionId
        val library = libraryNames[filter.key] ?: filter.key.libraryId
        remoteLibraryOriginLabel(connection, library)
    }
}

internal fun remoteLibraryOriginLabel(connectionName: String, libraryName: String): String =
    "$connectionName · $libraryName"

internal fun remoteLibraryStatusMessage(state: RemoteLibraryUiState): String? {
    val selectedKeys = state.libraries.filter { library ->
        library.enabled && when (val filter = state.filter) {
            RemoteBrowseFilter.All -> true
            is RemoteBrowseFilter.Connection -> library.key.account.connectionId == filter.connectionId
            is RemoteBrowseFilter.Library -> library.key == filter.key
        }
    }.map { it.key }
    val failed = selectedKeys.mapNotNull { key ->
        (state.syncStatuses[key] as? RemoteLibrarySyncStatus.Failed)?.let { key to it }
    }
    return when {
        failed.isNotEmpty() -> {
            val names = failed.map { (key, _) -> state.libraries.firstOrNull { it.key == key }?.name ?: key.libraryId }
            if (failed.size == 1) {
                "${names.single()}: ${remoteLibraryFailureMessage(failed.single().second.error)}"
            } else {
                "${failed.size} of ${selectedKeys.size} libraries need attention: ${names.joinToString(", ")}"
            }
        }
        state.syncErrorMessage != null -> state.syncErrorMessage
        state.isSyncing -> "Updating library index…"
        state.lastSyncedAtMs == null -> null
        state.isStale -> "Offline — showing the saved library"
        else -> "Library index up to date"
    }
}

internal fun remoteLibraryFailureMessage(error: Throwable): String = when (error) {
    is java.io.IOException -> "Could not reach the remote server."
    else -> "Remote request failed. Try again."
}

internal fun remoteLibraryGridColumnCount(widthDp: Float): Int = when {
    widthDp < 600f -> 2
    else -> ((widthDp - 32f + 12f) / (180f + 12f)).toInt().coerceAtLeast(2)
}

internal fun remoteLibraryEmptyMessage(state: RemoteLibraryUiState, hasQuery: Boolean, query: String = ""): String? = when {
    state.isLoading -> null
    hasQuery -> if (query.isBlank()) "No books match your search." else "No books match “$query”. Clear search to see all books."
    state.neverSynced && state.isSyncing -> "Building library index…"
    state.neverSynced -> "Could not build the library index."
    else -> "No books in this library."
}
