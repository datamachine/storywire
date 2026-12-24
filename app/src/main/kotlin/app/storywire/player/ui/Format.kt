package app.storywire.player.ui

import kotlin.math.roundToLong

/** Formats a millisecond duration as `h:mm:ss` (or `m:ss` under an hour). */
fun formatTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "$hours:${minutes.pad()}:${seconds.pad()}"
    } else {
        "$minutes:${seconds.pad()}"
    }
}

/** Formats a duration for book metadata, such as `17h 35m` or `42m`. */
fun formatDurationReadable(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours}h"
        minutes > 0L -> "${minutes}m"
        else -> "${seconds}s"
    }
}

/** Formats a playback speed as `1×`, `1.25×`, `0.75×`, etc. */
fun formatSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100) / 100f
    val text = if (rounded == rounded.toInt().toFloat()) rounded.toInt().toString() else rounded.toString()
    return "${text}×"
}

/** Formats remaining time as `-h:mm:ss`. */
fun formatTimeRemaining(ms: Long, durationMs: Long): String {
    val remaining = (durationMs - ms).coerceAtLeast(0L)
    return "-${formatTime(remaining)}"
}

/** Formats remaining time with explicit meaning for readers who do not infer a leading minus. */
fun formatTimeLeft(ms: Long, durationMs: Long, playbackSpeed: Float = 1f): String {
    val safeSpeed = playbackSpeed.validSpeed()
    val wallClockRemaining = listeningTimeMs(durationMs - ms, playbackSpeed)
    val speedSuffix = if (kotlin.math.abs(safeSpeed - 1f) < 0.001f) "" else " at ${formatSpeed(safeSpeed)}"
    return "${formatTime(wallClockRemaining)} left$speedSuffix"
}

private fun Long.pad(): String = toString().padStart(2, '0')

internal fun listeningTimeMs(remainingMs: Long, speed: Float): Long {
    return (remainingMs.coerceAtLeast(0L).toDouble() / speed.validSpeed()).roundToLong()
}

private fun Float.validSpeed(): Float = takeIf { it.isFinite() && it > 0f } ?: 1f
