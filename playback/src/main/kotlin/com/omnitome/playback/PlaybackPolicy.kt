package com.omnitome.playback

import com.omnitome.model.Book
import com.omnitome.model.BookMath

/**
 * Centralized audiobook playback policy. Kept out of Compose so it can be tested and tuned in one
 * place.
 */
object PlaybackPolicy {

    /** A book is complete when within this many ms of the end of the final part. */
    const val COMPLETION_THRESHOLD_MS = 5_000L

    fun isComplete(book: Book, wholeBookPositionMs: Long): Boolean {
        val total = book.totalDurationMs
        if (total == BookMath.UNKNOWN_DURATION_MS || total <= 0L) return false
        return wholeBookPositionMs >= total - COMPLETION_THRESHOLD_MS
    }

    /**
     * Auto-rewind amount for a pause whose duration is [pausedDurationMs]. Short pauses rewind
     * nothing; longer pauses rewind more. The policy seam is intentionally data-only so the
     * thresholds can evolve without touching the player.
     */
    fun rewindForPause(pausedDurationMs: Long): Long = when {
        pausedDurationMs < 3_000L -> 0L
        pausedDurationMs < 30_000L -> 1_000L
        pausedDurationMs < 60_000L -> 3_000L
        pausedDurationMs < 5 * 60_000L -> 5_000L
        else -> 10_000L
    }
}
