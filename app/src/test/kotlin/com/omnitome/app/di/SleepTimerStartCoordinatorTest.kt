package com.omnitome.app.di

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerStartCoordinatorTest {

    @Test
    fun cancelBeforePreferenceReadCompletesPreventsTimerStart() = runTest {
        val preference = CompletableDeferred<Boolean>()
        var starts = 0
        val coordinator = SleepTimerStartCoordinator(
            scope = backgroundScope,
            readResetOnMovement = { preference.await() },
            startTimer = { _, _ -> starts += 1 },
        )

        coordinator.start(60_000L)
        runCurrent()
        coordinator.cancel()
        preference.complete(true)
        advanceUntilIdle()

        assertEquals(0, starts)
    }
}
