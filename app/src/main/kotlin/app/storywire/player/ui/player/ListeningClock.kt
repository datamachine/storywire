package app.storywire.player.ui.player

import app.storywire.player.ui.listeningTimeMs
import kotlin.math.roundToLong

/** Round absolute timestamps before subtracting so both rows tick on the same second. */
internal class ListeningClock(
    private val bookPositionMs: Long,
    private val speed: Float,
    private val ticking: Boolean = true,
) {
    private val listeningTick = listeningTimeMs(bookPositionMs, speed) / 1_000

    // Sample audiobook time at the same listening-second boundary as both countdowns.
    // Pauses and scrubs instead show the exact selected position.
    private val elapsedTick = if (ticking) {
        (listeningTick * speed.toDouble() * 1_000).roundToLong() / 1_000
    } else {
        bookPositionMs / 1_000
    }

    fun elapsedMs(positionMs: Long): Long {
        if (!ticking) return positionMs.coerceAtLeast(0L)
        val start = bookPositionMs - positionMs
        return (elapsedTick - start / 1_000).coerceAtLeast(0L) * 1_000
    }

    fun finishAtMs(nowMs: Long, audioLeftMs: Long): Long = nowMs + listeningTimeMs(audioLeftMs, speed)

    fun remainingMs(audioLeftMs: Long): Long {
        val end = listeningTimeMs(bookPositionMs + audioLeftMs, speed) / 1_000
        return (end - listeningTick).coerceAtLeast(0L) * 1_000
    }
}
