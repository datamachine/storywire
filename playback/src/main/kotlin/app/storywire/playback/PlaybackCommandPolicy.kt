@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import androidx.media3.common.Player

/** Commands that would let a controller replace or mutate the service-owned playlist. */
internal object PlaybackCommandPolicy {

    /** Equivalent command-set policy for deterministic tests and other non-MediaSession callers. */
    fun withoutPlaylistMutation(commands: Set<Int>): Set<Int> = commands.filterNot(::isPlaylistMutation).toSet()

    /** Removes every Media3 command that can change playlist membership or its current item. */
    fun withoutPlaylistMutation(commands: Player.Commands): Player.Commands = commands.buildUpon()
        .remove(Player.COMMAND_SET_MEDIA_ITEM)
        .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
        .build()

    fun isPlaylistMutation(command: @Player.Command Int): Boolean =
        command == Player.COMMAND_SET_MEDIA_ITEM || command == Player.COMMAND_CHANGE_MEDIA_ITEMS

    /**
     * Next and previous seek by time instead of changing parts when [skipInsteadOfParts] is on.
     * Keep them available whenever time seeking is, even at playlist boundaries or with one part,
     * because Media3 drops a media key when the matching player command is unavailable.
     */
    fun skipByTimeNavigationCommands(
        skipInsteadOfParts: Boolean,
        canSeekForward: Boolean,
        canSeekBack: Boolean,
    ): Set<Int> = if (skipInsteadOfParts && canSeekForward && canSeekBack) {
        SKIP_BY_TIME_NAVIGATION_COMMANDS
    } else {
        emptySet()
    }

    private val SKIP_BY_TIME_NAVIGATION_COMMANDS = setOf(
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    )
}
