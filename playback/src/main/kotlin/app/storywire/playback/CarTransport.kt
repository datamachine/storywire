@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import app.storywire.model.Book
import app.storywire.model.TransportSettings

internal object CarCommands {
    val previous = SessionCommand("app.storywire.CAR_PREVIOUS_CHAPTER", Bundle.EMPTY)
    val next = SessionCommand("app.storywire.CAR_NEXT_CHAPTER", Bundle.EMPTY)
    val bookmark = SessionCommand("app.storywire.CAR_BOOKMARK", Bundle.EMPTY)
}

internal fun Book.carChapterTarget(
    index: Int,
    offsetMs: Long,
    playing: Boolean,
    forward: Boolean,
): PlayerSeek? {
    if (!hasChapterNavigation() || index !in parts.indices) return null
    val position = wholeBookPosition(index, offsetMs)
    val state = PlaybackState.Idle.copy(
        currentPartIndex = index,
        currentPartPositionMs = offsetMs,
        wholeBookDurationMs = totalDurationMs,
        wholeBookPositionMs = position,
        currentChapterIndex = chapters.indexOfLast { it.startMs <= position }.takeIf { it >= 0 },
    )
    val section = if (hasFileChapters()) {
        partSection(state, parts[index].durationMs, parts.size)
    } else {
        chapterSection(state, chapters)
    }
    return if (forward) section.next else section.previousTarget(playing)
}

internal fun carButtons(settings: TransportSettings, chapters: Boolean): List<CommandButton> {
    fun skip(forward: Boolean, ms: Long): CommandButton {
        val icon = when (ms) {
            5_000L -> if (forward) CommandButton.ICON_SKIP_FORWARD_5 else CommandButton.ICON_SKIP_BACK_5
            10_000L -> if (forward) CommandButton.ICON_SKIP_FORWARD_10 else CommandButton.ICON_SKIP_BACK_10
            15_000L -> if (forward) CommandButton.ICON_SKIP_FORWARD_15 else CommandButton.ICON_SKIP_BACK_15
            30_000L -> if (forward) CommandButton.ICON_SKIP_FORWARD_30 else CommandButton.ICON_SKIP_BACK_30
            else -> if (forward) CommandButton.ICON_SKIP_FORWARD else CommandButton.ICON_SKIP_BACK
        }
        val direction = if (forward) "forward" else "back"
        return CommandButton.Builder(icon)
            .setDisplayName("Skip $direction ${ms / 1000} seconds")
            .setPlayerCommand(if (forward) Player.COMMAND_SEEK_FORWARD else Player.COMMAND_SEEK_BACK)
            .setSlots(if (forward) CommandButton.SLOT_FORWARD else CommandButton.SLOT_BACK)
            .build()
    }
    fun extra(icon: Int, label: String, command: SessionCommand) = CommandButton.Builder(icon)
        .setDisplayName(label)
        .setSessionCommand(command)
        .setSlots(CommandButton.SLOT_OVERFLOW)
        .build()

    return buildList {
        add(skip(forward = false, ms = settings.backMs))
        add(skip(forward = true, ms = settings.forwardMs))
        if (chapters) {
            add(extra(CommandButton.ICON_PREVIOUS, "Previous chapter", CarCommands.previous))
            add(extra(CommandButton.ICON_NEXT, "Next chapter", CarCommands.next))
        }
        add(extra(CommandButton.ICON_BOOKMARK_UNFILLED, "Bookmark", CarCommands.bookmark))
    }
}

internal fun carTimeLeft(durationMs: Long, positionMs: Long): String? {
    if (durationMs <= 0L) return null
    val remaining = durationMs - positionMs.coerceIn(0L, durationMs)
    if (remaining == 0L) return "0 min left"
    if (remaining < 60_000L) return "<1 min left"
    val minutes = remaining / 60_000L
    return if (minutes < 60) "$minutes min left" else "${minutes / 60}h ${minutes % 60}m left"
}
