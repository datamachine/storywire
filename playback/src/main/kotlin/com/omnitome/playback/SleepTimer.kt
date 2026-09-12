package com.omnitome.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private var job: Job? = null
    private val stateLock = Any()
    private var timerGeneration = 0L
    private var activeGeneration: Long? = null
    private var monitorGeneration: Long? = null
    private var deadlineMs = 0L
    private var originalDurationMs = 0L

    val isActive: Boolean get() = _remainingMs.value > 0L

    fun start(durationMs: Long, resetOnMovement: Boolean = false, onFinished: () -> Unit) {
        val timerJob = synchronized(stateLock) {
            cancelLocked()
            val generation = ++timerGeneration
            activeGeneration = generation
            originalDurationMs = durationMs
            deadlineMs = nowMs() + durationMs
            _remainingMs.value = durationMs

            val newJob = scope.launch(start = CoroutineStart.LAZY) {
                countDown(generation, onFinished)
            }
            job = newJob

            if (resetOnMovement) {
                monitorGeneration = generation
                motionResetMonitor.start {
                    resetForMovement(generation)
                }
            }
            newJob
        }
        timerJob.start()
    }

    fun cancel() {
        synchronized(stateLock) {
            cancelLocked()
        }
    }

    private suspend fun countDown(generation: Long, onFinished: () -> Unit) {
        while (true) {
            val remaining = synchronized(stateLock) {
                if (activeGeneration != generation) null else {
                    (deadlineMs - nowMs()).coerceAtLeast(0L).also { _remainingMs.value = it }
                }
            } ?: return

            if (remaining == 0L) {
                val completed = synchronized(stateLock) {
                    if (activeGeneration != generation) {
                        false
                    } else if (deadlineMs > nowMs()) {
                        null
                    } else {
                        activeGeneration = null
                        deadlineMs = 0L
                        originalDurationMs = 0L
                        job = null
                        _remainingMs.value = 0L
                        stopMonitorLocked(generation)
                        true
                    }
                }
                when (completed) {
                    true -> {
                        onFinished()
                        return
                    }
                    false -> return
                    null -> continue
                }
            }

            delay(minOf(remaining, 1_000L))
        }
    }

    private fun resetForMovement(generation: Long) {
        synchronized(stateLock) {
            if (activeGeneration != generation || monitorGeneration != generation) return

            deadlineMs = nowMs() + originalDurationMs
            _remainingMs.value = originalDurationMs
        }
    }

    private fun cancelLocked() {
        ++timerGeneration
        activeGeneration = null
        job?.cancel()
        job = null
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
