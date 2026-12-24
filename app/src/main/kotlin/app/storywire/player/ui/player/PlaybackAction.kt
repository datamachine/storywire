package app.storywire.player.ui.player

/** The primary transport action for the current book. */
enum class PlaybackAction { Play, Resume, Pause, Loading, Retry }

fun playbackAction(
    isActive: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    hasError: Boolean,
    hasSavedProgress: Boolean,
): PlaybackAction = when {
    hasError -> PlaybackAction.Retry
    isActive && isBuffering -> PlaybackAction.Loading
    isActive && isPlaying -> PlaybackAction.Pause
    hasSavedProgress -> PlaybackAction.Resume
    else -> PlaybackAction.Play
}

fun playbackActionLabel(
    isActive: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    hasError: Boolean,
    hasSavedProgress: Boolean,
): String = playbackActionLabel(playbackAction(isActive, isPlaying, isBuffering, hasError, hasSavedProgress))

fun playbackActionLabel(action: PlaybackAction): String = when (action) {
    PlaybackAction.Play -> "Play"
    PlaybackAction.Resume -> "Resume listening"
    PlaybackAction.Pause -> "Pause"
    PlaybackAction.Loading -> "Loading…"
    PlaybackAction.Retry -> "Retry playback"
}
