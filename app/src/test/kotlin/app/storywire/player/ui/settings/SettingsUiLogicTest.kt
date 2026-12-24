package app.storywire.player.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsUiLogicTest {
    @Test
    fun exportDescriptionExplainsScope() {
        assertEquals(
            "Includes books in your library and removed books; audio files are not included.",
            exportRecordsDescription(),
        )
    }

    @Test
    fun contextRewindCopyExplainsThePlaybackAdjustment() {
        assertEquals("Context rewind", contextRewindLabel())
        assertEquals(
            "Replay a little audio when you return after a break",
            contextRewindDescription(),
        )
    }
}
