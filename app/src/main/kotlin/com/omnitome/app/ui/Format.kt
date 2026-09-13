package com.omnitome.app.ui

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
fun formatTimeLeft(ms: Long, durationMs: Long): String {
    val remaining = (durationMs - ms).coerceAtLeast(0L)
    return "${formatTime(remaining)} left"
}

private fun Long.pad(): String = toString().padStart(2, '0')
