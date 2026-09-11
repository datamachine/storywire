package com.omnitome.playback

import kotlinx.coroutines.CoroutineScope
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
class SleepTimer(private val scope: CoroutineScope) {

    private val _remainingMs = MutableStateFlow(0L)
    val remainingMs: StateFlow<Long> = _remainingMs.asStateFlow()

    private var job: Job? = null

    val isActive: Boolean get() = _remainingMs.value > 0L

    fun start(durationMs: Long, onFinished: () -> Unit) {
        cancel()
        _remainingMs.value = durationMs
        job = scope.launch {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            while (_remainingMs.value > 0L) {
                delay(1_000L)
                _remainingMs.value = (durationMs - (android.os.SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(0L)
            }
            onFinished()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _remainingMs.value = 0L
    }
}
