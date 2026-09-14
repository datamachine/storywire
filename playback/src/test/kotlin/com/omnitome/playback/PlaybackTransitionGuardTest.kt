package com.omnitome.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import androidx.media3.datasource.DataSource
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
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
        val expected = remoteSession(FakeResolver(), "session-old", "book-old")
        val current = remoteSession(FakeResolver(), "session-new", "book-new")
        var closedSession: RemoteSessionIdentity? = null

        val closed = closeRemoteSessionIfCurrent(
            expected = expected,
            current = { current },
            closeSession = { closedSession = it },
            clearCurrent = {},
        )

        assertFalse(closed)
        assertEquals(null, closedSession)
    }

    @Test
    fun matchingCloseUsesResolverThatOpenedSessionWhenIdsCollide() = runTest {
        val firstResolver = FakeResolver()
        val secondResolver = FakeResolver()
        val first = remoteSession(firstResolver, "colliding-session", "book-one")
        val second = remoteSession(secondResolver, "colliding-session", "book-two")
        var current: RemoteSessionIdentity? = first

        assertTrue(
            closeRemoteSessionIfCurrent(
                expected = first,
                current = { current },
                closeSession = { identity ->
                    identity.resolver.closeSession(identity.session)
                },
                clearCurrent = { current = null },
            ),
        )

        assertEquals(listOf(first.session), firstResolver.closed)
        assertTrue(secondResolver.closed.isEmpty())
        assertEquals(null, current)
        assertFalse(second.matchesCurrent(first))
    }

    private fun remoteSession(
        resolver: RemotePlaybackResolver,
        id: String,
        catalogBookId: String,
    ) = RemoteSessionIdentity(
        resolver = resolver,
        session = ResolvedPlaybackSession(
            id = id,
            book = SourceBookRef(SourceAccount("connection", "user"), "library", catalogBookId),
            parts = emptyList(),
            dataSourceFactory = DataSource.Factory { error("not opened") },
        ),
        catalogBookId = catalogBookId,
    )

    private class FakeResolver : RemotePlaybackResolver {
        val closed = mutableListOf<ResolvedPlaybackSession>()

        override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession = error("not opened")

        override suspend fun closeSession(session: ResolvedPlaybackSession) {
            closed += session
        }
    }
}
