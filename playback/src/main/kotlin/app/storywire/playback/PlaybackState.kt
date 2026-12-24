package app.storywire.playback

import app.storywire.model.BookMath

/**
 * Observable, whole-book-oriented snapshot of the player. Compose observes this; it never touches
 * the [androidx.media3.exoplayer.ExoPlayer] instance directly.
 */
data class PlaybackState(
    val isActive: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val wholeBookPositionMs: Long,
    val wholeBookDurationMs: Long,
    val currentPartIndex: Int,
    val currentPartPositionMs: Long,
    val currentChapterIndex: Int?,
    val playbackSpeed: Float,
    val hasError: Boolean,
    val errorMessage: String? = null,
) {
    val isComplete: Boolean
        get() = wholeBookDurationMs != BookMath.UNKNOWN_DURATION_MS &&
            wholeBookDurationMs > 0L &&
            wholeBookPositionMs >= wholeBookDurationMs

    companion object {
        val Idle = PlaybackState(
            isActive = false,
            isPlaying = false,
            isBuffering = false,
            wholeBookPositionMs = 0L,
            wholeBookDurationMs = 0L,
            currentPartIndex = 0,
            currentPartPositionMs = 0L,
            currentChapterIndex = null,
            playbackSpeed = 1f,
            hasError = false,
        )
    }
}
