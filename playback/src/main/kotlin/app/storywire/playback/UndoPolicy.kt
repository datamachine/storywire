package app.storywire.playback

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.SavedPosition

/**
 * Holds the one transient navigation target available to an immediate Undo action.
 *
 * The playback adapter must pass the transport state observed immediately before the
 * navigation through the [onSeek] overload that accepts [wasPlaying]. This state is
 * intentionally not added to [HistoryEvent], whose persisted schema remains unchanged.
 */
class UndoPolicy {
    private var current: UndoTarget? = null
    private var cause: String? = null

    /** Records a seek with a paused-state default for adapters without transport state. */
    fun onSeek(event: HistoryEvent, cause: String, nowElapsedMs: Long, timeoutMs: Long) {
        onSeek(event, cause, nowElapsedMs, timeoutMs, wasPlaying = false)
    }

    /** Records an eligible player navigation and its pre-navigation transport state. */
    fun onSeek(
        event: HistoryEvent,
        cause: String,
        nowElapsedMs: Long,
        timeoutMs: Long,
        wasPlaying: Boolean,
    ) {
        if (event.kind != EventKind.SEEK || !isEligibleCause(cause)) return

        val existing = current
        val sameGroup = existing != null &&
            existing.bookId == event.origin.recordBookId &&
            this.cause == cause &&
            existing.expiresAtElapsedMs > nowElapsedMs

        val expiresAt = nowElapsedMs + timeoutMs
        current = if (sameGroup) {
            existing!!.copy(eventId = event.id, expiresAtElapsedMs = expiresAt)
        } else {
            UndoTarget(
                bookId = event.origin.recordBookId,
                origin = event.origin,
                eventId = event.id,
                groupId = event.id,
                wasPlaying = wasPlaying,
                expiresAtElapsedMs = expiresAt,
            )
        }
        this.cause = cause
    }

    /** Returns the live target, expiring it at the exact elapsed-time deadline. */
    fun target(nowElapsedMs: Long): SavedPosition? {
        val target = current ?: return null
        if (nowElapsedMs >= target.expiresAtElapsedMs) {
            invalidate()
            return null
        }
        return target.origin
    }

    /** Returns the live target metadata without consuming it, or null when expired. */
    fun liveTarget(nowElapsedMs: Long): UndoTarget? {
        target(nowElapsedMs)
        return current
    }

    /** Consumes and returns the complete target once, or null when none is live. */
    fun consume(): UndoTarget? {
        val result = current
        invalidate()
        return result
    }

    /** Consumes only when the caller still refers to the current event. */
    fun consumeIfCurrent(eventId: String): UndoTarget? {
        if (current?.eventId != eventId) return null
        return consume()
    }

    /** Clears any pending target. */
    fun invalidate() {
        current = null
        cause = null
    }

    private fun isEligibleCause(cause: String): Boolean =
        cause == "scrub" || cause == "skip" || cause == "chapter" ||
            cause == "part" || cause == "sleep_recovery" || cause == "bookmark" || cause.startsWith("external_")
}

data class UndoTarget(
    val bookId: String,
    val origin: SavedPosition,
    val eventId: String,
    val groupId: String,
    val wasPlaying: Boolean,
    val expiresAtElapsedMs: Long,
)
