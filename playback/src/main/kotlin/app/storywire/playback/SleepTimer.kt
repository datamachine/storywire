package app.storywire.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * Counts down a sleep-timer duration and invokes [onFinished] (wired by the app layer to pause
 * playback). Emits remaining time for the UI.
 */
class SleepTimer(
    private val scope: CoroutineScope,
    private val motionResetMonitor: MotionResetMonitor,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {

    private val _remainingMs = MutableStateFlow(0L)
    val remainingMs: StateFlow<Long> = _remainingMs.asStateFlow()

    private val _inGrace = MutableStateFlow(false)
    val inGrace: StateFlow<Boolean> = _inGrace.asStateFlow()
    private var graceDeadline = 0L
    private var job: Job? = null
    private val stateLock = Any()
    private var timerGeneration = 0L
    private var activeGeneration: Long? = null
    private var monitorGeneration: Long? = null
    private var chapterRemaining: (() -> Long)? = null
    private var extensionListener: ((Boolean) -> Unit)? = null
    private var deadlineMs = 0L
    private var originalDurationMs = 0L

    val isActive: Boolean get() = _remainingMs.value > 0L

    fun start(
        durationMs: Long,
        resetOnMovement: Boolean = false,
        extensionMs: Long = 0L,
        allowGrace: () -> Boolean = { false },
        onExtended: (resume: Boolean) -> Unit = {},
        chapterRemainingMs: (() -> Long)? = null,
        onFinished: () -> Unit,
    ) {
        val timerJob = synchronized(stateLock) {
            cancelLocked()
            val generation = ++timerGeneration
            activeGeneration = generation
            extensionListener = onExtended
            chapterRemaining = chapterRemainingMs
            originalDurationMs = durationMs
            deadlineMs = nowMs() + durationMs
            _remainingMs.value = durationMs

            val newJob = scope.launch(start = CoroutineStart.LAZY) {
                countDown(generation, allowGrace, onFinished)
            }
            job = newJob

            if (resetOnMovement) {
                monitorGeneration = generation
                motionResetMonitor.start {
                    extend(generation, extensionMs)?.let(onExtended)
                }
            }
            newJob
        }
        timerJob.start()
    }

    /** An explicit extension switches a chapter stop to a timed countdown. */
    fun extendActive(extraMs: Long): Boolean {
        val notify = synchronized(stateLock) {
            if (!isActive || extraMs <= 0L) return false
            val now = nowMs()
            val remaining = chapterRemaining?.invoke() ?: (deadlineMs - now)
            if (remaining <= 0L) return false
            chapterRemaining = null
            deadlineMs = now + remaining + extraMs
            _remainingMs.value = deadlineMs - now
            extensionListener
        }
        notify?.invoke(false)
        return true
    }

    fun cancel() {
        synchronized(stateLock) {
            cancelLocked()
        }
    }

    fun cancelGrace() {
        synchronized(stateLock) {
            if (_inGrace.value) cancelLocked()
        }
    }

    private suspend fun countDown(generation: Long, allowGrace: () -> Boolean, onFinished: () -> Unit) {
        while (true) {
            val remaining = synchronized(stateLock) {
                if (activeGeneration != generation) return
                val now = nowMs()
                if (_inGrace.value) {
                    if (now >= graceDeadline) {
                        cancelLocked()
                        return
                    }
                    // Recheck promptly after a shake, without running a second timer.
                    return@synchronized minOf(200L, graceDeadline - now)
                }
                val left = (chapterRemaining?.invoke() ?: (deadlineMs - now)).coerceAtLeast(0L)
                deadlineMs = now + left
                _remainingMs.value = left
                left
            }
            if (remaining == 0L) {
                onFinished()
                synchronized(stateLock) {
                    if (activeGeneration != generation) return
                    chapterRemaining = null
                    if (monitorGeneration != generation || !allowGrace()) {
                        activeGeneration = null
                        extensionListener = null
                        job = null
                        stopMonitorLocked(generation)
                        return
                    }
                    graceDeadline = nowMs() + 30_000L
                    _inGrace.value = true
                }
                continue
            }
            val interval = if (remaining <= FADE_DURATION_MS) 200L else 1_000L
            delay(minOf(remaining.coerceAtLeast(50L), interval))
        }
    }

    /** Null ignores a stale sensor event. Only a grace-period shake requests playback. */
    private fun extend(generation: Long, extensionMs: Long): Boolean? = synchronized(stateLock) {
        if (activeGeneration != generation || monitorGeneration != generation) return null
        val now = nowMs()
        val resume = _inGrace.value
        if (resume && now >= graceDeadline) return null
        if (!resume && _remainingMs.value == 0L) return null
        chapterRemaining = null
        deadlineMs = if (extensionMs > 0L) maxOf(now, deadlineMs) + extensionMs else now + originalDurationMs
        _inGrace.value = false
        _remainingMs.value = deadlineMs - now
        resume
    }

    private fun cancelLocked() {
        ++timerGeneration
        activeGeneration = null
        extensionListener = null
        _inGrace.value = false
        job?.cancel()
        job = null
        chapterRemaining = null
        deadlineMs = 0L
        originalDurationMs = 0L
        _remainingMs.value = 0L
        stopMonitorLocked()
    }

    private fun stopMonitorLocked(generation: Long? = null) {
        if (monitorGeneration != null && (generation == null || monitorGeneration == generation)) {
            monitorGeneration = null
            motionResetMonitor.stop()
        }
    }
}

private const val FADE_DURATION_MS = 30_000L

internal fun sleepFadeGain(remainingMs: Long): Float =
    if (remainingMs in 1L..FADE_DURATION_MS) remainingMs.toFloat() / FADE_DURATION_MS else 1f

/** Only attenuate the service player. System media volume belongs to the listener. */
internal suspend fun applySleepFade(
    remainingMs: Flow<Long>,
    readVolume: () -> Float,
    setVolume: (Float) -> Unit,
    isPlaying: () -> Boolean,
) {
    var originalVolume: Float? = null
    remainingMs.distinctUntilChangedBy { it.coerceAtMost(FADE_DURATION_MS) }.collectLatest { remaining ->
        val gain = sleepFadeGain(remaining)
        if (gain < 1f) {
            val baseline = originalVolume ?: readVolume().also { originalVolume = it }
            setVolume(baseline * gain)
        } else {
            val baseline = originalVolume ?: return@collectLatest
            // The controller queues its pause on expiry. Avoid a burst of full volume
            // while the player is still processing that command.
            if (remaining == 0L && isPlaying()) delay(150L)
            if (remaining > 0L) {
                val from = readVolume()
                repeat(10) { step ->
                    delay(40L)
                    setVolume(from + (baseline - from) * (step + 1) / 10f)
                }
            }
            setVolume(baseline)
            originalVolume = null
        }
    }
}
