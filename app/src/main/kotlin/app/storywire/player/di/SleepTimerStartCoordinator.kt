package app.storywire.player.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class SleepTimerStartCoordinator<T>(
    private val scope: CoroutineScope,
    private val readSettings: suspend () -> T,
    private val startTimer: (durationMs: Long, settings: T) -> Unit,
) {
    private val stateLock = Any()
    private var pendingStart: Job? = null
    private var pendingGeneration: Long? = null
    private var generation = 0L
    private val _isPending = MutableStateFlow(false)
    val isPending: StateFlow<Boolean> = _isPending.asStateFlow()

    fun start(durationMs: Long) {
        val (previousStart, newStart) = synchronized(stateLock) {
            val requestGeneration = ++generation
            val previousStart = pendingStart
            val newStart = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val settings = readSettings()
                    synchronized(stateLock) {
                        if (generation != requestGeneration) return@launch
                        pendingStart = null
                        pendingGeneration = null
                        _isPending.value = false
                        // Keep the ownership boundary serialized with cancellation. A cancel
                        // racing this block either wins before the timer starts or cancels the
                        // active timer after it has been installed.
                        startTimer(durationMs, settings)
                    }
                } finally {
                    synchronized(stateLock) {
                        if (pendingGeneration == requestGeneration) {
                            pendingStart = null
                            pendingGeneration = null
                            _isPending.value = false
                        }
                    }
                }
            }
            pendingStart = newStart
            pendingGeneration = requestGeneration
            _isPending.value = true
            previousStart to newStart
        }
        previousStart?.cancel()
        newStart.start()
    }

    fun cancel() {
        synchronized(stateLock) {
            generation += 1L
            pendingStart?.cancel()
            pendingStart = null
            pendingGeneration = null
            _isPending.value = false
        }
    }

    /** Invalidates a pending replacement without changing an already active timer. */
    fun cancelPendingStart() {
        cancel()
    }
}
