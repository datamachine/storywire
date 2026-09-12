package com.omnitome.playback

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
    val resolver: Any?,
    val sessionId: String,
    val catalogBookId: String?,
) {
    /** Uses resolver instance identity as well as protocol/session identity. */
    fun matchesCurrent(current: RemoteSessionIdentity?): Boolean =
        current != null &&
            resolver === current.resolver &&
            sessionId == current.sessionId &&
            catalogBookId == current.catalogBookId
}

/** Runs a queued close only while its captured session identity is still current. */
internal suspend fun closeRemoteSessionIfCurrent(
    expected: RemoteSessionIdentity,
    current: () -> RemoteSessionIdentity?,
    closeSession: suspend (String) -> Unit,
    clearCurrent: () -> Unit,
): Boolean {
    if (!expected.matchesCurrent(current())) return false
    closeSession(expected.sessionId)
    if (!expected.matchesCurrent(current())) return false
    clearCurrent()
    return true
}
