@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.storywire.playback

import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import app.storywire.model.Book
import app.storywire.model.TransportSettings

val playbackSpeedPresets = listOf(1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

internal fun nextCarSpeed(current: Float) = playbackSpeedPresets.firstOrNull { it > current }
    ?: playbackSpeedPresets.first()

internal fun carSpeedLabel(rate: Float) = "${rate.toString().removeSuffix(".0")}×"

internal object CarCommands {
    val nextBook = SessionCommand("app.storywire.CAR_NEXT_BOOK", Bundle.EMPTY)
    val speed = SessionCommand("app.storywire.CAR_SPEED", Bundle.EMPTY)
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
    val section = playbackSection(index, offsetMs).second
    return if (forward) section.next else section.previousTarget(playing)
}

private fun Book.playbackSection(index: Int, offsetMs: Long): Pair<Int?, PlayerSection> {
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
    return state.currentChapterIndex to section
}

internal data class SessionDisplay(val title: String, val subtitle: String, val description: String?)

private val trackLabel = Regex("""(Track \d+) of \d+""")
private val chapterLabel = Regex(
    """Chapter\s+(\d+|[a-z]+(?:[ -][a-z]+)?)(?:\s*(?:[:–—]|\s-)\s*(\S.*))?""",
    RegexOption.IGNORE_CASE,
)
private val chapterNumbers = buildMap {
    val small = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    small.forEachIndexed { number, word -> put(word, number) }
    val tens = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    tens.forEachIndexed { index, word ->
        val base = (index + 2) * 10
        put(word, base)
        for (unit in 1..9) put("$word ${small[unit]}", base + unit)
    }
}

internal fun compactCarLabel(label: String): String {
    trackLabel.matchEntire(label)?.let { return it.groupValues[1] }
    val (prefix, name) = chapterLabel.matchEntire(label)?.destructured ?: return label
    val number = prefix.toIntOrNull() ?: chapterNumbers[prefix.lowercase().replace('-', ' ')] ?: return label
    return name.ifEmpty { "Ch. $number" }
}

internal fun Book.phoneDisplay(index: Int, offsetMs: Long, speed: Float): SessionDisplay? {
    if (index !in parts.indices) return null
    val (marker, section) = playbackSection(index, offsetMs)
    val rate = speed.takeIf { it.isFinite() && it > 0f } ?: 1f
    val remaining = carTimeLeft(section.durationMs, section.elapsedMs, rate)?.replace(" min", "m")
    val elapsed = timestamp(section.elapsedMs, compact = true)
    val label = if (chapters.isNotEmpty() || parts.size > 1) {
        val name = compactCarLabel(sectionTitle(index, marker))
        // Reserve space for both times on narrow phone cards.
        if (name.codePointCount(0, name.length) > 12) name.substring(0, name.offsetByCodePoints(0, 11)).trimEnd() + "…"
        else name
    } else null
    val subtitle = listOfNotNull(label, elapsed, remaining).joinToString(" · ")
    return SessionDisplay(title, subtitle, null)
}

internal fun Book.carDisplay(
    index: Int,
    offsetMs: Long,
    speed: Float,
    finish: ((Long) -> String)? = null,
    notice: String? = null,
): SessionDisplay? {
    if (index !in parts.indices) return null
    val rate = speed.takeIf { it.isFinite() && it > 0f } ?: 1f
    val position = wholeBookPosition(index, offsetMs)
    val bookLeft = carTimeLeft(totalDurationMs, position, rate)
    val estimate = if (bookLeft != null && finish != null) {
        "Ends " + finish(((totalDurationMs - position.coerceIn(0L, totalDurationMs)) / rate.toDouble()).toLong())
    } else null
    val fields = buildList {
        notice?.let { add(it) }
        if (hasChapterNavigation() || chapters.isNotEmpty() && !hasFileChapters()) {
            val (marker, section) = playbackSection(index, offsetMs)
            val label = compactCarLabel(sectionTitle(index, marker))
            val time = carTimeLeft(section.durationMs, section.elapsedMs, rate)?.replace(" min", "m")
            // The split dashboard may truncate the subtitle after only a few words.
            time?.let { add(it) }
            add(label)
            if (estimate != null) add(estimate)
            else bookLeft?.let { add("Book " + it.removeSuffix(" left").replace(" min", "m")) }
        } else {
            bookLeft?.let { add(it) }
            (estimate ?: author)?.let { add(it) }
        }
        if (rate != 1f && notice != carSpeedLabel(rate)) add(carSpeedLabel(rate))
    }
    return SessionDisplay(title, fields.joinToString(" · "), bookLeft)
}

internal fun carButtons(
    settings: TransportSettings,
    chapters: Boolean,
    hasNextBook: Boolean = false,
): List<CommandButton> {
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
        add(extra(CommandButton.ICON_PLAYBACK_SPEED, "Playback speed", CarCommands.speed))
        add(extra(CommandButton.ICON_BOOKMARK_UNFILLED, "Bookmark", CarCommands.bookmark))
        if (hasNextBook) add(extra(CommandButton.ICON_QUEUE_NEXT, "Next book", CarCommands.nextBook))
    }
}

internal fun carTimeLeft(durationMs: Long, positionMs: Long, speed: Float = 1f): String? {
    if (durationMs <= 0L) return null
    val remaining = ((durationMs - positionMs.coerceIn(0L, durationMs)) / speed.toDouble()).toLong()
    if (remaining == 0L) return "0 min left"
    if (remaining < 60_000L) return "<1 min left"
    val minutes = remaining / 60_000L
    return if (minutes < 60) "$minutes min left" else "${minutes / 60}h ${minutes % 60}m left"
}
