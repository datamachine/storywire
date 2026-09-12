package com.omnitome.app.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class SleepTimerStartCoordinator(
    private val scope: CoroutineScope,
    private val readResetOnMovement: suspend () -> Boolean,
    private val startTimer: (durationMs: Long, resetOnMovement: Boolean) -> Unit,
) {
    private var pendingStart: Job? = null
    private var generation = 0L

    fun start(durationMs: Long) {
        val requestGeneration = ++generation
        pendingStart?.cancel()
        pendingStart = scope.launch {
            val resetOnMovement = readResetOnMovement()
            if (generation != requestGeneration) return@launch
            startTimer(durationMs, resetOnMovement)
        }
    }

    fun cancel() {
        generation += 1L
        pendingStart?.cancel()
        pendingStart = null
    }
}
