package app.storywire.player.di

/** Elapsed listening time ignores pauses and buffering, and is independent of media speed. */
internal class SleepListeningTime(
    playing: Boolean,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private var startedAt = if (playing) now() else null
    private var accumulatedMs = 0L

    fun update(playing: Boolean) {
        val start = startedAt
        if (playing && start == null) {
            startedAt = now()
        } else if (!playing && start != null) {
            accumulatedMs += now() - start
            startedAt = null
        }
    }

    fun finish(): Long {
        update(playing = false)
        return accumulatedMs
    }
}
