package app.storywire.player.ui.connection

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexAuthorizationLauncherTest {
    @Test
    fun launcherOpensTheAuthorizationUrlBeforeAwaitingReturn() = runTest {
        val launcher = RecordingLauncher()

        launcher.open("https://app.plex.tv/auth#test")

        assertEquals(listOf("https://app.plex.tv/auth#test"), launcher.opened)
        assertTrue(launcher.awaitReturnOrCancellation())
    }

    private class RecordingLauncher : PlexAuthorizationLauncher {
        val opened = mutableListOf<String>()
        override fun open(url: String) { opened += url }
        override suspend fun awaitReturnOrCancellation() = true
    }
}
