package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.BookMath

/**
 * Centralized audiobook playback policy. Kept out of Compose so it can be tested and tuned in one
 * place.
 */
object PlaybackPolicy {

    /** A book is complete when within this many ms of the end of the final part. */
    const val COMPLETION_THRESHOLD_MS = BookMath.COMPLETION_THRESHOLD_MS

    fun isComplete(book: Book, wholeBookPositionMs: Long): Boolean {
        val total = book.totalDurationMs
        if (total == BookMath.UNKNOWN_DURATION_MS || total <= 0L) return false
        return wholeBookPositionMs >= total - COMPLETION_THRESHOLD_MS
    }

    /**
     * Context replay amount for a pause whose duration is [pausedDurationMs]. Short pauses do
     * not move the position; longer breaks replay progressively more context.
     */
    fun rewindForPause(pausedDurationMs: Long): Long = when {
        pausedDurationMs < 5 * 60_000L -> 0L
        pausedDurationMs < 60 * 60_000L -> 10_000L
        pausedDurationMs < 24 * 60 * 60_000L -> 30_000L
        else -> 60_000L
    }.takeIf { pausedDurationMs >= 0L } ?: 0L

    fun contextRewindAmount(
        pausedDurationMs: Long,
        enabled: Boolean,
        explicitPositionSelected: Boolean,
        isComplete: Boolean,
    ): Long = if (enabled && !explicitPositionSelected && !isComplete) {
        rewindForPause(pausedDurationMs)
    } else {
        0L
    }
}
