package com.omnitome.app.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryEmptyStateTest {
    @Test
    fun disconnectedEmptyLibraryPrioritizesLocalImportAndConnection() {
        assertEquals(
            EmptyLibraryCopy(
                title = "Your next listen starts here",
                description = "Add an audiobook file or folder, or connect Audiobookshelf to get started.",
                primaryAction = EmptyLibraryAction.AddAudiobook,
                secondaryAction = EmptyLibraryAction.ConnectAudiobookshelf,
            ),
            emptyLibraryCopy(isConnected = false),
        )
    }

    @Test
    fun connectedEmptyLibraryPrioritizesRemoteBrowsingAndLocalImport() {
        assertEquals(
            EmptyLibraryCopy(
                title = "Choose your first book",
                description = "Browse your Audiobookshelf library or add an audiobook from this device.",
                primaryAction = EmptyLibraryAction.BrowseAudiobookshelf,
                secondaryAction = EmptyLibraryAction.AddLocalAudiobook,
            ),
            emptyLibraryCopy(isConnected = true),
        )
    }
}
