package app.storywire.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    @Test
    fun onlyAcceptedHeadsetExtensionsNotifyTheCurrentTimer() = runTest {
        val timer = SleepTimer(backgroundScope, FakeMotionResetMonitor()) { testScheduler.currentTime }
        val extensions = mutableListOf<Boolean>()
        timer.start(10_000L, onExtended = { error("Replaced timer") }) {}
        timer.start(10_000L, onExtended = { extensions.add(it) }) {}
        assertEquals(false, timer.extendActive(0L))
        assertTrue(timer.extendActive(5_000L))
        timer.cancel()
        assertEquals(false, timer.extendActive(5_000L))
        assertEquals(listOf(false), extensions)
    }

    @Test
    fun chapterStopTracksPlaybackAndExtensionChangesToWallClockTime() = runTest {
        val timer = SleepTimer(backgroundScope, FakeMotionResetMonitor()) { testScheduler.currentTime }
        var left = 3000L
        var count = 0
        assertEquals(false, timer.extendActive(5000))
        timer.start(left, chapterRemainingMs = { left }) { count++ }
        advanceTimeBy(6000)
        assertEquals(3000L, timer.remainingMs.value)
        left = 500
        assertTrue(timer.extendActive(5000))
        left = 0
        advanceTimeBy(5400)
        assertEquals(0, count)
        advanceTimeBy(200)
        assertEquals(1, count)
        assertEquals(false, timer.extendActive(5000))
    }

    @Test
    fun additiveShakesPreserveRemainingTimeAndGraceStartsFresh() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }
        val resumes = mutableListOf<Boolean>()
        var pauses = 0
        timer.start(
            durationMs = 60_000L,
            resetOnMovement = true,
            extensionMs = 300_000L,
            allowGrace = { true },
            onExtended = { resumes.add(it) },
        ) { pauses++ }
        advanceTimeBy(15_000L)
        monitor.reportMovement()
        assertEquals(345_000L, timer.remainingMs.value)
        advanceTimeBy(345_000L)
        runCurrent()
        assertTrue(timer.inGrace.value)
        advanceTimeBy(29_999L)
        monitor.reportMovement()
        assertEquals(false, timer.inGrace.value)
        assertEquals(300_000L, timer.remainingMs.value)
        assertEquals(listOf(false, true), resumes)
        advanceTimeBy(330_200L)
        monitor.reportMovement()
        assertEquals(2, pauses)
        assertEquals(false, timer.inGrace.value)
        assertEquals(1, monitor.stopCalls)
        assertEquals(listOf(false, true), resumes)
    }

    @Test
    fun manualPauseAndCancelledGraceNeverResume() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }
        for (eligible in listOf(false, true)) {
            timer.start(
                durationMs = 1_000L,
                resetOnMovement = true,
                allowGrace = { eligible },
                onExtended = { error("Unexpected resume") },
            ) {}
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(eligible, timer.inGrace.value)
            timer.cancelGrace()
            monitor.reportMovement()
            assertEquals(false, timer.inGrace.value)
        }
    }

    @Test
    fun fadeUsesOriginalVolumeAndRestoresItOnMovementCancelAndExpiry() = runTest {
        val monitor = FakeMotionResetMonitor()
        val timer = SleepTimer(backgroundScope, monitor) { testScheduler.currentTime }
        var volume = 0.6f
        var playing = true
        backgroundScope.launch {
            applySleepFade(timer.remainingMs, { volume }, { volume = it }, { playing })
        }
        timer.start(60_000L, resetOnMovement = true) { playing = false }
        advanceTimeBy(45_000L)
        runCurrent()
        assertEquals(0.3f, volume, 0.001f)
        monitor.reportMovement()
        advanceTimeBy(200L)
        assertTrue(volume > 0.3f && volume < 0.6f)
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(0.6f, volume, 0.001f)
        advanceTimeBy(54_500L)
        runCurrent()
        assertEquals(0.1f, volume, 0.001f)
        timer.cancel()
        advanceTimeBy(200L)
        assertEquals(0.6f, volume, 0.001f)
        timer.start(30_000L) { playing = false }
        advanceTimeBy(30_200L)
        assertEquals(false, playing)
        assertEquals(0.6f, volume, 0.001f)
    }

    @Test
    fun fadeOnlyAttenuatesDuringFinalThirtySeconds() {
        assertEquals(1f, sleepFadeGain(60_000L))
        assertEquals(1f, sleepFadeGain(30_000L))
        assertEquals(0.5f, sleepFadeGain(15_000L))
        assertEquals(1f, sleepFadeGain(0L))
    }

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
