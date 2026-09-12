package com.omnitome.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    @Test
    fun enabledMovementResetsToOriginalDuration() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(60_000L, resetOnMovement = true) {}
        advanceTimeBy(25_000L)
        runCurrent()
        assertTrue(timer.remainingMs.value < 60_000L)

        monitor.reportMovement()

        assertEquals(60_000L, timer.remainingMs.value)
        assertEquals(1, monitor.startCalls)
    }

    @Test
    fun disabledMovementDoesNotStartMonitorOrResetTimer() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(60_000L, resetOnMovement = false) {}
        advanceTimeBy(25_000L)
        runCurrent()
        val beforeMovement = timer.remainingMs.value

        monitor.reportMovement()

        assertEquals(0, monitor.startCalls)
        assertTrue(timer.remainingMs.value <= beforeMovement)
    }

    @Test
    fun cancelStopsMonitorAndClearsRemainingTime() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(60_000L, resetOnMovement = true) {}
        timer.cancel()

        assertEquals(1, monitor.stopCalls)
        assertEquals(0L, timer.remainingMs.value)
    }

    @Test
    fun expiryStopsMonitorAndInvokesCompletionOnce() = runTest {
        val monitor = FakeMotionResetMonitor()
        var completions = 0
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }

        timer.start(2_000L, resetOnMovement = true) { completions += 1 }
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(1, completions)
        assertEquals(1, monitor.stopCalls)
        assertEquals(0L, timer.remainingMs.value)
    }

    @Test
    fun movementAtExpiryPreventsStaleExpiryCompletion() = runTest {
        val monitor = FakeMotionResetMonitor()
        var reportMovementAtExpiry = true
        var completions = 0
        val timer = SleepTimer(backgroundScope, monitor) {
            if (reportMovementAtExpiry && testScheduler.currentTime == 2_000L) {
                reportMovementAtExpiry = false
                monitor.reportMovement()
            }
            testScheduler.currentTime
        }

        timer.start(2_000L, resetOnMovement = true) { completions += 1 }
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(0, completions)
        assertEquals(2_000L, timer.remainingMs.value)
        assertEquals(0, monitor.stopCalls)
    }

    private class FakeMotionResetMonitor : MotionResetMonitor {
        var startCalls = 0
        var stopCalls = 0
        var isStarted = false
            private set
        private var onMovement: (() -> Unit)? = null

        override fun start(onMovement: () -> Unit) {
            startCalls += 1
            isStarted = true
            this.onMovement = onMovement
        }

        override fun stop() {
            stopCalls += 1
            isStarted = false
            onMovement = null
        }

        fun reportMovement() {
            onMovement?.invoke()
        }
    }
}
