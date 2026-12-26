@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import app.storywire.model.TransportSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class CarTransportTest {
    @Test
    fun nextBookOnlyAppearsWhenAnotherBookIsQueued() {
        val buttons = carButtons(TransportSettings(), chapters = false, hasNextBook = true)
        assertEquals(CarCommands.nextBook, buttons.last().sessionCommand)
        assertEquals(CarCommands.bookmark, carButtons(TransportSettings(), chapters = false).last().sessionCommand)
    }

    @Test
    fun chapterActionsFollowTheTimedSkipsAndKeepBookmarkAvailable() {
        val buttons = carButtons(TransportSettings(), chapters = true)
        assertEquals(
            listOf(CarCommands.previous, CarCommands.next, CarCommands.speed, CarCommands.bookmark),
            buttons.drop(2).map { it.sessionCommand },
        )
        buttons.drop(2).forEach { assertEquals(CommandButton.SLOT_OVERFLOW, it.slots[0]) }
    }

    @Test
    fun primaryButtonsSeekByConfiguredTimeEvenWhenHeadsetKeysChangeParts() {
        val (back, forward, speed, save) = carButtons(
            TransportSettings(backMs = 15_000L, forwardMs = 30_000L, skipInsteadOfParts = false),
            chapters = false,
        )
        assertEquals(CommandButton.SLOT_BACK, back.slots[0])
        assertEquals(Player.COMMAND_SEEK_BACK, back.playerCommand)
        assertEquals(CommandButton.ICON_SKIP_BACK_15, back.icon)
        assertEquals(CommandButton.SLOT_FORWARD, forward.slots[0])
        assertEquals(Player.COMMAND_SEEK_FORWARD, forward.playerCommand)
        assertEquals(CommandButton.ICON_SKIP_FORWARD_30, forward.icon)
        assertEquals(CarCommands.speed, speed.sessionCommand)
        assertEquals(CarCommands.bookmark, save.sessionCommand)
        assertEquals(CommandButton.SLOT_OVERFLOW, save.slots[0])
    }
}
