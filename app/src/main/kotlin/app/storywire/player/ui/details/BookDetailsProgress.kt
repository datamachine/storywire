package app.storywire.player.ui.details

import app.storywire.model.PlaybackProgress
import app.storywire.playback.PlaybackState

internal data class BookDetailsProgress(val positionMs: Long, val durationMs: Long, val isLive: Boolean) {
    val fraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

internal fun bookDetailsProgress(
    bookId: String,
    saved: PlaybackProgress?,
    playingBookId: String?,
    playback: PlaybackState,
): BookDetailsProgress? {
    if (playingBookId == bookId && playback.isActive) {
        return BookDetailsProgress(playback.wholeBookPositionMs, playback.wholeBookDurationMs, isLive = true)
    }
    if (saved == null || !saved.hasStarted || saved.isComplete) return null
    return BookDetailsProgress(saved.positionMs, saved.durationMs, isLive = false)
}
