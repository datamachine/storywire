package com.omnitome.app.di

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerStartCoordinatorTest {

    @Test
    fun cancelBeforePreferenceReadCompletesPreventsTimerStart() = runTest {
        val preference = CompletableDeferred<Boolean>()
        var starts = 0
        val coordinator = SleepTimerStartCoordinator(
            scope = this,
            readResetOnMovement = { preference.await() },
            startTimer = { _, _ -> starts += 1 },
        )

        coordinator.start(60_000L)
        runCurrent()
        assertTrue(coordinator.isPending.value)
        coordinator.cancel()
        assertFalse(coordinator.isPending.value)
        preference.complete(true)
        runCurrent()

        assertEquals(0, starts)
    }

    @Test
    fun uncancelledPreferenceReadStartsTimer() = runTest {
        val preference = CompletableDeferred<Boolean>()
        var starts = 0
        val coordinator = SleepTimerStartCoordinator(
            scope = this,
            readResetOnMovement = { preference.await() },
            startTimer = { _, _ -> starts += 1 },
        )

        coordinator.start(60_000L)
        runCurrent()
        preference.complete(true)
        runCurrent()

        assertEquals(1, starts)
        assertFalse(coordinator.isPending.value)
    }

    @Test
    fun expiryCancelsPendingReplacementStart() = runTest {
        val replacementPreference = CompletableDeferred<Boolean>()
        var reads = 0
        val startedDurations = mutableListOf<Long>()
        val coordinator = SleepTimerStartCoordinator(
            scope = this,
            readResetOnMovement = {
                if (reads++ == 0) false else replacementPreference.await()
            },
            startTimer = { durationMs, _ -> startedDurations += durationMs },
        )

        coordinator.start(60_000L)
        runCurrent()
        coordinator.start(120_000L)
        runCurrent()
        assertTrue(coordinator.isPending.value)

        coordinator.cancelPendingStart()
        replacementPreference.complete(true)
        runCurrent()

        assertEquals(listOf(60_000L), startedDurations)
        assertFalse(coordinator.isPending.value)
    }
}
