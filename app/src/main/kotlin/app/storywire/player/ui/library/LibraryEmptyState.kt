package app.storywire.player.ui.library

enum class EmptyLibraryAction {
    ConnectPlex,
    ConnectRemoteSource,
    BrowseRemoteLibraries,
    AddLocalAudiobook,
}

data class EmptyLibraryCopy(
    val title: String,
    val description: String,
    val primaryAction: EmptyLibraryAction,
    val secondaryAction: EmptyLibraryAction,
)

fun emptyLibraryCopy(isConnected: Boolean): EmptyLibraryCopy = if (isConnected) {
    EmptyLibraryCopy(
        title = "Choose your first book",
        description = "Browse your connected libraries or add an audiobook from this device.",
        primaryAction = EmptyLibraryAction.BrowseRemoteLibraries,
        secondaryAction = EmptyLibraryAction.AddLocalAudiobook,
    )
} else {
    EmptyLibraryCopy(
        title = "Stories connected in sound.",
        description = "Connect a server to browse your audiobooks, or add a file or folder from this device.",
        primaryAction = EmptyLibraryAction.ConnectPlex,
        secondaryAction = EmptyLibraryAction.ConnectRemoteSource,
    )
}
