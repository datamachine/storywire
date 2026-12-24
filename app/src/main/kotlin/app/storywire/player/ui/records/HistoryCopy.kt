package app.storywire.player.ui.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.OperationStatus

internal const val HISTORY_PREVIEW_DURATION_MS = 12_000L

/** Human-readable session status; interrupted navigation-only sessions show both facts. */
fun historySessionLabel(session: HistorySession): String = when {
    session.interrupted && session.navigationOnly -> "Interrupted · Position changes only"
    session.interrupted -> "Interrupted"
    session.navigationOnly -> "Position changes only"
    else -> "Listening session"
}

/** Describes a recorded event without exposing internal event kind names. */
internal fun historyEventPhrase(event: HistoryEvent): String = when (event.kind) {
    EventKind.START -> "Started listening"
    EventKind.RESUME -> "Resumed listening"
    EventKind.PAUSE -> "Paused"
    EventKind.STOP -> "Stopped"
    EventKind.COMPLETE -> "Finished"
    EventKind.CHECKPOINT -> "Auto-saved"
    EventKind.SEEK -> when (event.reason) {
        "part" -> "Changed part"
        "chapter" -> "Moved to a chapter"
        else -> "Moved to a new position"
    }
    EventKind.RECOVERY -> when (event.reason) {
        "context_rewind" -> "Rewound after a break"
        "undo" -> "Undid a position change"
        else -> "Returned to a saved position"
    }
}

/** Maps stored causes to plain language only when they add detail beyond the event phrase. */
internal fun historyEventReasonLabel(reason: String?): String? {
    val value = reason?.trim().orEmpty()
    return when {
        value.isEmpty() || value == "user" -> null
        value in setOf("part", "chapter", "context_rewind", "undo", "restore") -> null
        value == "scrub" -> "Used the progress bar"
        value == "skip" -> "Used skip controls"
        value == "bookmark" -> "Opened a bookmark"
        value == "sleep_recovery" -> "Returned from a sleep timer"
        value == "queue" -> "Continued from the queue"
        value.startsWith("external_") -> "Changed with an external control"
        else -> value.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}

/** Returns null for completed operations; non-completed operations stay visibly unconfirmed. */
internal fun historyEventStatusLabel(status: OperationStatus): String? = when (status) {
    OperationStatus.COMPLETED -> null
    OperationStatus.PENDING -> "Outcome not recorded"
    OperationStatus.FAILED -> "Failed"
    OperationStatus.INTERRUPTED -> "Interrupted"
}

internal fun historyClearTitle(bookTitle: String?): String {
    val title = bookTitle?.trim().orEmpty()
    return if (title.isNotEmpty() && title.length <= MAX_TITLE_IN_DIALOG_TITLE) "Clear history for $title?" else "Clear history?"
}

internal fun historyClearParagraphs(bookTitle: String?, bookIsPlaying: Boolean): List<String> {
    val title = bookTitle?.trim().orEmpty()
    val subject = if (title.isNotEmpty() && title.length > MAX_TITLE_IN_DIALOG_TITLE) title else null
    val scope = if (subject != null) {
        "This deletes all listening sessions, saved positions, and position changes for $subject. It can't be undone."
    } else {
        "This deletes all listening sessions, saved positions, and position changes for this book. It can't be undone."
    }
    return buildList {
        add(scope)
        add("Listening insights will no longer include this book's sessions. Bookmarks and your current listening position stay.")
        if (bookIsPlaying) add("If this book is playing, a new session starts from your current position.")
    }
}

internal fun historyRetainedBannerBody(): String =
    "You can review this history, but saved positions can't be previewed or opened until the book is relinked."

internal fun historyUnavailableBannerBody(): String =
    "History is still available to review. Reconnect this book's source to preview or open a saved position."

internal fun historyPreviewRemainingLabel(remainingMs: Long): String {
    val seconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
    return if (seconds == 1L) "1 second left" else "$seconds seconds left"
}

private const val MAX_TITLE_IN_DIALOG_TITLE = 32
