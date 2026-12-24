package app.storywire.playback

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlin.coroutines.coroutineContext

/** Serializes service transitions and invalidates work that has not crossed teardown yet. */
internal class PlaybackTransitionGuard {
    private val mutex = Mutex()

    @Volatile
    private var teardownStarted = false
    @Volatile
    private var activeJob: Job? = null

    fun beginTeardown() {
        teardownStarted = true
        activeJob?.cancel()
    }

    fun isTeardownStarted(): Boolean = teardownStarted

    fun checkActive() {
        check(!teardownStarted) { "Playback service is tearing down" }
    }

    suspend fun <T> withTransition(block: suspend () -> T): T = mutex.withLock {
        checkActive()
        activeJob = coroutineContext[Job]
        try {
            checkActive()
            block()
        } finally {
            activeJob = null
        }
    }

    suspend fun <T> withTransitionIfActive(block: suspend () -> T): T? = mutex.withLock {
        if (teardownStarted) return@withLock null
        activeJob = coroutineContext[Job]
        try {
            if (teardownStarted) return@withLock null
            block()
        } finally {
            activeJob = null
        }
    }

    suspend fun <T> withTeardown(block: suspend () -> T): T = mutex.withLock { block() }
}

/** Identity captured by an asynchronous remote-session close request. */
internal data class RemoteSessionIdentity(
    val resolver: RemotePlaybackResolver,
    val session: ResolvedPlaybackSession,
    val catalogBookId: String?,
) {
    val directSource by lazy { DirectPlaySource(session.dataSourceFactory) }

    /** Uses resolver and exact session object identity, not a provider-local session id alone. */
    fun matchesCurrent(current: RemoteSessionIdentity?): Boolean =
        current != null &&
            resolver === current.resolver &&
            session === current.session &&
            catalogBookId == current.catalogBookId
}

/** Runs a queued close only while its captured session identity is still current. */
internal suspend fun closeRemoteSessionIfCurrent(
    expected: RemoteSessionIdentity,
    current: () -> RemoteSessionIdentity?,
    closeSession: suspend (RemoteSessionIdentity) -> Unit,
    clearCurrent: () -> Unit,
): Boolean {
    if (!expected.matchesCurrent(current())) return false
    closeSession(expected)
    if (!expected.matchesCurrent(current())) return false
    clearCurrent()
    return true
}
