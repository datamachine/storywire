package com.omnitome.app.ui.library

enum class EmptyLibraryAction {
    AddAudiobook,
    ConnectAudiobookshelf,
    BrowseAudiobookshelf,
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
        description = "Browse your Audiobookshelf library or add an audiobook from this device.",
        primaryAction = EmptyLibraryAction.BrowseAudiobookshelf,
        secondaryAction = EmptyLibraryAction.AddLocalAudiobook,
    )
} else {
    EmptyLibraryCopy(
        title = "Your next listen starts here",
        description = "Add an audiobook file or folder, or connect Audiobookshelf to get started.",
        primaryAction = EmptyLibraryAction.AddAudiobook,
        secondaryAction = EmptyLibraryAction.ConnectAudiobookshelf,
    )
}
