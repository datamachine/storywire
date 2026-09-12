package com.omnitome.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTransitionGuardTest {

    @Test
    fun teardownWaitsForSuspendedTransitionAndInvalidatesItsContinuation() = runTest {
        val guard = PlaybackTransitionGuard()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val transition = async {
            runCatching {
                guard.withTransition {
                    entered.complete(Unit)
                    withContext(NonCancellable) { resume.await() }
                    guard.checkActive()
                }
            }
        }
        entered.await()

        guard.beginTeardown()
        val teardown = async { guard.withTeardown { "teardown" } }
        runCurrent()
        assertFalse(teardown.isCompleted)
        resume.complete(Unit)
        runCurrent()
        assertTrue(runCatching { transition.await() }.isFailure)
        assertEquals("teardown", teardown.await())
    }

    @Test
    fun externalStopWaitsUntilReplacementReleasesTransitionBoundary() = runTest {
        val guard = PlaybackTransitionGuard()
        val replacementEntered = CompletableDeferred<Unit>()
        val releaseReplacement = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val replacement = async {
            guard.withTransition {
                replacementEntered.complete(Unit)
                releaseReplacement.await()
                events += "replacement"
            }
        }
        replacementEntered.await()
        val stop = async {
            guard.withTransition { events += "stop" }
        }
        runCurrent()
        assertFalse(stop.isCompleted)

        releaseReplacement.complete(Unit)
        replacement.await()
        stop.await()
        assertEquals(listOf("replacement", "stop"), events)
    }

    @Test
    fun staleQueuedCloseCannotCloseNewerRemoteSession() = runTest {
        val oldResolver = Any()
        val newResolver = Any()
        val expected = RemoteSessionIdentity(oldResolver, "session-old", "book-old")
        val current = RemoteSessionIdentity(newResolver, "session-new", "book-new")
        var closedSession: String? = null

        val closed = closeRemoteSessionIfCurrent(
            expected = expected,
            current = { current },
            closeSession = { closedSession = it },
            clearCurrent = {},
        )

        assertFalse(closed)
        assertEquals(null, closedSession)
    }
}
