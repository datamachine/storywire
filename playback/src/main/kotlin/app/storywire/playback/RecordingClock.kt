package app.storywire.playback

import android.os.SystemClock

/** Separate wall and monotonic clocks keep display timestamps out of scheduling decisions. */
interface RecordingClock {
    fun nowMs(): Long
    fun elapsedMs(): Long
}

object SystemRecordingClock : RecordingClock {
    override fun nowMs(): Long = System.currentTimeMillis()
    override fun elapsedMs(): Long = SystemClock.elapsedRealtime()
}
