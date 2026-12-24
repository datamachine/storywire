package app.storywire.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import android.net.Uri
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
    fun collidingSessionsKeepTheirOpenedOwnerFactoryAndCloseIdentity() = runTest {
        val sourceBook = SourceBookRef(SourceAccount("connection", "user"), "library", "book")
        val firstDataSource = MarkerDataSource()
        val secondDataSource = MarkerDataSource()
        val firstResolver = FakeResolver("colliding-session", DataSource.Factory { firstDataSource })
        val secondResolver = FakeResolver("colliding-session", DataSource.Factory { secondDataSource })
        val first = RemoteSessionIdentity(firstResolver, firstResolver.openBook(sourceBook), "book")
        var current: RemoteSessionIdentity? = first
        val factory = DynamicRemoteDataSourceFactory { current?.session?.dataSourceFactory }

        assertSame(firstDataSource, factory.createDataSource())
        val second = RemoteSessionIdentity(secondResolver, secondResolver.openBook(sourceBook), "book")
        current = second
        assertSame(secondDataSource, factory.createDataSource())

        assertFalse(
            closeRemoteSessionIfCurrent(
                expected = first,
                current = { current },
                closeSession = { identity -> identity.resolver.closeSession(identity.session) },
                clearCurrent = { current = null },
            ),
        )
        assertTrue(firstResolver.closed.isEmpty())
        assertTrue(secondResolver.closed.isEmpty())

        assertTrue(
            closeRemoteSessionIfCurrent(
                expected = second,
                current = { current },
                closeSession = { identity -> identity.resolver.closeSession(identity.session) },
                clearCurrent = { current = null },
            ),
        )
        assertEquals(listOf(sourceBook), firstResolver.opened)
        assertEquals(listOf(sourceBook), secondResolver.opened)
        assertTrue(firstResolver.closed.isEmpty())
        assertEquals(listOf(second.session), secondResolver.closed)
        assertEquals(null, current)
    }

    private class FakeResolver(
        private val sessionId: String,
        private val factory: DataSource.Factory,
    ) : RemotePlaybackResolver {
        val opened = mutableListOf<SourceBookRef>()
        val closed = mutableListOf<ResolvedPlaybackSession>()

        override suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession =
            ResolvedPlaybackSession(sessionId, ref, emptyList(), factory).also { opened += ref }

        override suspend fun closeSession(session: ResolvedPlaybackSession) {
            closed += session
        }
    }

    private class MarkerDataSource : DataSource {
        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long = 0L
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }
}
