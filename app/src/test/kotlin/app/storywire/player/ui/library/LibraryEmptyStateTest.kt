package app.storywire.player.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryEmptyStateTest {
    @Test
    fun disconnectedEmptyLibraryOffersPlexDirectly() {
        assertEquals(
            EmptyLibraryCopy(
                title = "Stories connected in sound.",
                description = "Connect a server to browse your audiobooks, or add a file or folder from this device.",
                primaryAction = EmptyLibraryAction.ConnectPlex,
                secondaryAction = EmptyLibraryAction.ConnectRemoteSource,
            ),
            emptyLibraryCopy(isConnected = false),
        )
    }

    @Test
    fun connectedEmptyLibraryPrioritizesRemoteBrowsingAndLocalImport() {
        assertEquals(
            EmptyLibraryCopy(
                title = "Choose your first book",
                description = "Browse your connected libraries or add an audiobook from this device.",
                primaryAction = EmptyLibraryAction.BrowseRemoteLibraries,
                secondaryAction = EmptyLibraryAction.AddLocalAudiobook,
            ),
            emptyLibraryCopy(isConnected = true),
        )
    }
}
