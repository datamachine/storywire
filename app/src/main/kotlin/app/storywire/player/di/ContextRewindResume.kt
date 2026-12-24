package app.storywire.player.di

import app.storywire.model.BookMath
import app.storywire.playback.PlaybackPolicy

/** Computes a process-recreation resume coordinate without mutating the persisted progress. */
internal fun contextRewindResumePosition(
    positionMs: Long,
    durationMs: Long,
    lastPlayedAtMs: Long?,
    nowMs: Long,
    enabled: Boolean,
    explicitPosition: Boolean,
): Long {
    val pausedDuration = lastPlayedAtMs?.let { nowMs - it } ?: -1L
    val amount = PlaybackPolicy.contextRewindAmount(
        pausedDurationMs = pausedDuration,
        enabled = enabled,
        explicitPositionSelected = explicitPosition,
        isComplete = durationMs != BookMath.UNKNOWN_DURATION_MS && durationMs > 0L &&
            positionMs >= durationMs - PlaybackPolicy.COMPLETION_THRESHOLD_MS,
    )
    return (positionMs - amount).coerceAtLeast(0L)
}
