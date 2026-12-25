package app.storywire.player.sync

import app.storywire.data.local.ProgressSyncRepository
import app.storywire.data.remote.RemoteProgressSync
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.BookPart
import app.storywire.model.PlaybackProgress
import app.storywire.model.PlaybackResource
import app.storywire.model.source.BookProgressSyncState
import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import app.storywire.model.source.SyncBaseline
import app.storywire.model.source.SyncConflict
import app.storywire.playback.PlaybackNavigationEvent
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressSyncCoordinatorTest {
    private val account = SourceAccount("connection", "user")
    private val ref = SourceBookRef(account, "library", "item")
    private val bookId = "book-1"

    @Test
    fun `first sync applies remote progress onto an unstarted local book`() = runTest {
        val library = FakeLibrary().apply { books[bookId] = book(progress = null) }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(42_000L, 100_000L, isComplete = false, updatedAtMs = 10L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository()
        val playback = FakePlayback()
        val coordinator = coordinator(library, repository, connections, playback)

        coordinator.syncBook(bookId)

        val restored = library.restored.single()
        assertEquals(42_000L, restored.positionMs)
        assertEquals(0, restored.partIndex)
        assertEquals(42_000L, restored.partPositionMs)
        val state = checkNotNull(repository.state(bookId))
        assertEquals(42_000L, state.baseline?.positionMs)
        assertNull(state.conflict)
        assertEquals(0, remote.pushCalls)
    }

    @Test
    fun `local progress pushes to the server and clears the pending outbox`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(25_000L, updatedAtMs = 100L))
        }
        val remote = FakeRemoteProgressSync(account)
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository()
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        coordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = true)

        val pushed = remote.pushed.single()
        assertEquals(25_000L, pushed.positionMs)
        assertEquals(100_000L, pushed.durationMs)
        assertFalse(pushed.isComplete)
        val state = checkNotNull(repository.state(bookId))
        assertFalse(state.pendingPush)
        assertEquals(25_000L, state.baseline?.positionMs)
    }

    @Test
    fun `both sides changing records a conflict and keeps local progress untouched`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(30_000L, updatedAtMs = 200L))
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(70_000L, 100_000L, isComplete = false, updatedAtMs = 300L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        coordinator.syncBook(bookId)

        assertEquals(30_000L, library.books.getValue(bookId).progress?.positionMs)
        assertTrue(library.restored.isEmpty())
        assertEquals(0, remote.pushCalls)
        val conflict = checkNotNull(repository.state(bookId)?.conflict)
        assertEquals(70_000L, conflict.remotePositionMs)
        assertFalse(conflict.remoteIsComplete)
        assertEquals(300L, conflict.remoteUpdatedAtMs)
    }

    @Test
    fun `actively playing audio records a conflict instead of jumping on a remote change`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(10_000L, updatedAtMs = 200L))
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(40_000L, 100_000L, isComplete = false, updatedAtMs = 300L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
        }
        val playback = FakePlayback().apply {
            currentBookId = bookId
            playing = true
        }
        val coordinator = coordinator(library, repository, connections, playback)

        coordinator.syncBook(bookId)

        assertTrue(playback.moves.isEmpty())
        assertTrue(library.restored.isEmpty())
        assertEquals(0, remote.pushCalls)
        assertNotNull(repository.state(bookId)?.conflict)
    }

    @Test
    fun `resolve keep local pushes the local position and clears the conflict`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(30_000L, updatedAtMs = 200L))
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(70_000L, 100_000L, isComplete = false, updatedAtMs = 300L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordConflict(bookId, account.connectionId, 70_000L, false, 300L)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        val result = coordinator.resolveConflictKeepLocal(bookId)

        assertTrue(result.isSuccess)
        assertEquals(30_000L, remote.pushed.single().positionMs)
        val state = checkNotNull(repository.state(bookId))
        assertNull(state.conflict)
        assertEquals(30_000L, state.baseline?.positionMs)
        assertFalse(state.pendingPush)
    }

    @Test
    fun `resolve use server moves a loaded book paused with the server sync cause`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(30_000L, updatedAtMs = 200L))
        }
        val remote = FakeRemoteProgressSync(account)
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordConflict(bookId, account.connectionId, 70_000L, false, 300L)
        }
        val playback = FakePlayback().apply {
            currentBookId = bookId
            playing = true
        }
        val coordinator = coordinator(library, repository, connections, playback)

        val result = coordinator.resolveConflictUseServer(bookId)

        assertTrue(result.isSuccess)
        assertEquals(listOf(Triple(bookId, 70_000L, "server_sync")), playback.moves)
        assertTrue(library.restored.isEmpty())
        val state = checkNotNull(repository.state(bookId))
        assertNull(state.conflict)
        assertEquals(70_000L, state.baseline?.positionMs)
    }

    @Test
    fun `resolve use server restores progress directly when the book is not loaded`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(30_000L, updatedAtMs = 200L))
        }
        val remote = FakeRemoteProgressSync(account)
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordConflict(bookId, account.connectionId, 70_000L, remoteIsComplete = true, remoteUpdatedAtMs = 300L)
        }
        val playback = FakePlayback()
        val coordinator = coordinator(library, repository, connections, playback)

        val result = coordinator.resolveConflictUseServer(bookId)

        assertTrue(result.isSuccess)
        val restored = library.restored.single()
        assertEquals(70_000L, restored.positionMs)
        assertTrue(restored.isComplete)
        assertTrue(playback.moves.isEmpty())
        val state = checkNotNull(repository.state(bookId))
        assertNull(state.conflict)
        assertEquals(70_000L, state.baseline?.positionMs)
        assertTrue(state.baseline?.isComplete == true)
    }

    @Test
    fun `stale push response does not clear a newer pending local write`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(20_000L, updatedAtMs = 200L))
        }
        val pushStarted = CompletableDeferred<Unit>()
        val releasePush = CompletableDeferred<Unit>()
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(10_000L, 100_000L, isComplete = false, updatedAtMs = 1L)
            pushGate = { pushStarted.complete(Unit); releasePush.await() }
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        val job = launch { coordinator.syncBook(bookId) }
        pushStarted.await()
        repository.markPendingPush(bookId, account.connectionId, 300L)
        releasePush.complete(Unit)
        job.join()

        val state = checkNotNull(repository.state(bookId))
        assertEquals(20_000L, remote.pushed.single().positionMs)
        assertTrue(state.pendingPush)
        assertEquals(300L, state.pendingLocalUpdatedAtMs)
    }

    @Test
    fun `disabling sync during a pull drops the late result before persisting`() = runTest {
        val library = FakeLibrary().apply { books[bookId] = book(progress = null) }
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(42_000L, 100_000L, isComplete = false, updatedAtMs = 10L)
            fetchGate = { fetchStarted.complete(Unit); releaseFetch.await() }
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository()
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        val job = launch { coordinator.syncBook(bookId) }
        fetchStarted.await()
        connections.enabled = false
        releaseFetch.complete(Unit)
        job.join()

        assertTrue(library.restored.isEmpty())
        assertNull(repository.state(bookId))
        assertEquals(0, remote.pushCalls)
    }

    @Test
    fun `removing the connection during a push drops the late success`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(20_000L, updatedAtMs = 200L))
        }
        val pushStarted = CompletableDeferred<Unit>()
        val releasePush = CompletableDeferred<Unit>()
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(10_000L, 100_000L, isComplete = false, updatedAtMs = 1L)
            pushGate = { pushStarted.complete(Unit); releasePush.await() }
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        val job = launch { coordinator.syncBook(bookId) }
        pushStarted.await()
        connections.active = false
        releasePush.complete(Unit)
        job.join()

        val state = checkNotNull(repository.state(bookId))
        assertEquals(10_000L, state.baseline?.positionMs)
    }

    @Test
    fun `older outbox timestamp can clear after pushing newer local progress`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(20_000L, updatedAtMs = 250L))
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(10_000L, 100_000L, isComplete = false, updatedAtMs = 1L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
            markPendingPush(bookId, account.connectionId, 150L)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        coordinator.syncBook(bookId)

        val state = checkNotNull(repository.state(bookId))
        assertEquals(20_000L, remote.pushed.single().positionMs)
        assertFalse(state.pendingPush)
        assertNull(state.pendingLocalUpdatedAtMs)
    }

    @Test
    fun `offline push stays queued and flushes after reconnecting`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(20_000L, updatedAtMs = 200L))
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(10_000L, 100_000L, isComplete = false, updatedAtMs = 1L)
            pushError = IOException("offline")
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        coordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = true)
        val queued = checkNotNull(repository.state(bookId))
        assertTrue(queued.pendingPush)
        assertNotNull(queued.lastError)
        assertEquals(10_000L, queued.baseline?.positionMs)
        assertTrue(remote.pushed.isEmpty())

        remote.pushError = null
        coordinator.flushPending(account.connectionId)

        val flushed = checkNotNull(repository.state(bookId))
        assertFalse(flushed.pendingPush)
        assertNull(flushed.lastError)
        assertEquals(20_000L, flushed.baseline?.positionMs)
        assertEquals(20_000L, remote.pushed.single().positionMs)
    }

    @Test
    fun `deleting a book never pushes zero or clears server progress`() = runTest {
        val library = FakeLibrary()
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(70_000L, 100_000L, isComplete = false, updatedAtMs = 300L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            markPendingPush(bookId, account.connectionId, 200L)
            recordConflict(bookId, account.connectionId, 70_000L, false, 300L)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        coordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = true)
        coordinator.syncBook(bookId)
        coordinator.flushPending(account.connectionId)
        val resolve = coordinator.resolveConflictKeepLocal(bookId)

        assertTrue(resolve.isFailure)
        assertTrue(remote.pushed.isEmpty())
        assertTrue(library.restored.isEmpty())
    }

    @Test
    fun `checkpoint pushes are throttled to forty five seconds while playing`() = runTest {
        var now = 1_000L
        val library = FakeLibrary().apply {
            books[bookId] = book(progress = local(15_000L, updatedAtMs = 100L))
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(10_000L, 100_000L, isComplete = false, updatedAtMs = 1L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordSynced(bookId, account.connectionId, 10_000L, false, 1L, pushedLocalUpdatedAtMs = null)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback(), clock = { now })

        coordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = false)
        assertEquals(1, remote.pushCalls)

        library.books[bookId] = book(progress = local(20_000L, updatedAtMs = 200L))
        now += 10_000L
        coordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = false)
        assertEquals(1, remote.pushCalls)

        now += 35_000L
        coordinator.onLocalProgressChanged(bookId, isTerminalOrPaused = false)
        assertEquals(2, remote.pushCalls)
    }

    @Test
    fun `unsupported duration mapping leaves local progress untouched and records no push`() = runTest {
        val library = FakeLibrary().apply {
            books[bookId] = book(
                progress = null,
                totalDurationMs = BookMath.UNKNOWN_DURATION_MS,
                partDurationMs = BookMath.UNKNOWN_DURATION_MS,
            )
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(42_000L, 100_000L, isComplete = false, updatedAtMs = 10L)
        }
        val connections = FakeConnections(remote)
        val repository = FakeProgressSyncRepository().apply {
            recordConflict(bookId, account.connectionId, 42_000L, false, 10L)
        }
        val coordinator = coordinator(library, repository, connections, FakePlayback())

        coordinator.syncBook(bookId)

        assertTrue(library.restored.isEmpty())
        assertEquals(0, remote.pushCalls)
        assertNull(repository.state(bookId)?.conflict)
    }

    @Test
    fun `a seek committed during a pull survives and becomes a conflict`() = runTest {
        val repository = FakeProgressSyncRepository()
        repository.recordSynced(bookId, account.connectionId, 10_000L, false, 1L, null)
        val library = FakeLibrary().apply {
            books[bookId] = book(local(10_000L, 1L))
            beforeApply = {
                books[bookId] = book(local(25_000L, 3L))
                repository.markPendingPush(bookId, account.connectionId, 3L)
            }
        }
        val remote = FakeRemoteProgressSync(account).apply {
            progress = RemoteBookProgress(40_000L, 100_000L, false, 2L)
        }
        coordinator(library, repository, FakeConnections(remote), FakePlayback()).syncBook(bookId)

        assertTrue(library.restored.isEmpty())
        val state = checkNotNull(repository.state(bookId))
        assertEquals(3L, state.pendingLocalUpdatedAtMs)
        assertEquals(40_000L, state.conflict?.remotePositionMs)
    }

    @Test
    fun `only an explicit zero resets an established server position`() = runTest {
        val repository = FakeProgressSyncRepository()
        repository.recordSynced(bookId, account.connectionId, 10_000L, false, 1L, null)
        val library = FakeLibrary().apply { books[bookId] = book(local(10_000L, 1L)) }
        val remote = FakeRemoteProgressSync(account)
        val coordinator = coordinator(library, repository, FakeConnections(remote), FakePlayback())

        coordinator.syncBook(bookId)
        assertTrue(library.restored.isEmpty())
        assertEquals(0, remote.pushCalls)
        assertEquals(10_000L, repository.state(bookId)?.baseline?.positionMs)
        assertNotNull(repository.state(bookId)?.lastError)

        remote.progress = RemoteBookProgress(0L, 100_000L, false, 2L)
        coordinator.syncBook(bookId)
        assertEquals(0L, library.restored.single().positionMs)
        assertNull(repository.state(bookId)?.lastError)
    }

    @Test
    fun `paused scrubs and history restores queue offline and send the latest position`() = runTest {
        val repository = FakeProgressSyncRepository()
        val library = FakeLibrary()
        val remote = FakeRemoteProgressSync(account).apply { fetchError = IOException("offline") }
        val coordinator = coordinator(library, repository, FakeConnections(remote), FakePlayback())
        for ((index, cause) in listOf("scrub", "bookmark").withIndex()) {
            val position = 20_000L + index * 10_000L
            library.books[bookId] = book(local(position, position))
            coordinator.onNavigationCompleted(
                PlaybackNavigationEvent(bookId, cause, position, 0, position, cause, wasPlaying = false),
            )
            assertEquals(position, repository.state(bookId)?.pendingLocalUpdatedAtMs)
        }
        remote.fetchError = null
        coordinator.flushPending()
        assertEquals(30_000L, remote.pushed.single().positionMs)
        assertFalse(checkNotNull(repository.state(bookId)).pendingPush)
    }

    private fun coordinator(
        library: FakeLibrary,
        repository: FakeProgressSyncRepository,
        connections: FakeConnections,
        playback: FakePlayback,
        clock: () -> Long = { 1_000L },
    ) = ProgressSyncCoordinator(
        repository = repository,
        connections = connections,
        bookProvider = { id -> library.books[id] },
        applyServerProgress = library::applyServerProgress,
        bookIdsForConnection = { connectionId ->
            library.books.values
                .filter { it.sourceRef?.account?.connectionId == connectionId }
                .map { it.id }
        },
        playback = playback,
        clock = clock,
    )

    private fun local(positionMs: Long, updatedAtMs: Long) = PlaybackProgress(
        bookId = bookId,
        positionMs = positionMs,
        durationMs = 100_000L,
        isComplete = false,
        updatedAtMs = updatedAtMs,
        partIndex = 0,
        partPositionMs = positionMs,
    )

    private fun book(
        progress: PlaybackProgress?,
        totalDurationMs: Long = 100_000L,
        partDurationMs: Long = 100_000L,
    ) = Book(
        id = bookId,
        title = "Book",
        author = "Author",
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = totalDurationMs,
        parts = listOf(
            BookPart(
                id = "$bookId-part",
                title = "Part 1",
                index = 0,
                durationMs = partDurationMs,
                resource = PlaybackResource.Source(SourcePartRef(ref, "$bookId-audio")),
            ),
        ),
        chapters = emptyList(),
        progress = progress,
        addedAtMs = 1L,
        lastPlayedAtMs = null,
        sourceRef = ref,
    )
}

private class FakeLibrary {
    val books = mutableMapOf<String, Book>()
    val restored = mutableListOf<PlaybackProgress>()

    var beforeApply: suspend () -> Unit = {}

    suspend fun applyServerProgress(expected: PlaybackProgress?, progress: PlaybackProgress): Boolean {
        beforeApply()
        val existing = books[progress.bookId] ?: return false
        if (existing.progress != expected) return false
        restored += progress
        books[progress.bookId] = existing.copy(progress = progress)
        return true
    }
}

private class FakeRemoteProgressSync(override val account: SourceAccount) : RemoteProgressSync {
    var progress: RemoteBookProgress? = null
    var fetchError: Exception? = null
    var pushError: Exception? = null
    var fetchGate: (suspend () -> Unit)? = null
    var pushGate: (suspend () -> Unit)? = null
    var fetchCalls = 0
    var pushCalls = 0
    val pushed = mutableListOf<RemoteBookProgress>()

    override suspend fun fetchProgress(ref: SourceBookRef): RemoteBookProgress? {
        require(ref.account == account)
        fetchCalls++
        fetchGate?.invoke()
        fetchError?.let { throw it }
        return progress
    }

    override suspend fun pushProgress(ref: SourceBookRef, progress: RemoteBookProgress) {
        require(ref.account == account)
        pushCalls++
        pushGate?.invoke()
        pushError?.let { throw it }
        pushed += progress
        this.progress = progress
    }
}

private class FakeConnections(private val remote: FakeRemoteProgressSync) : ProgressSyncConnections {
    var enabled = true
    var active = true

    override fun isProgressSyncEnabled(account: SourceAccount): Boolean =
        enabled && active && account == remote.account

    override suspend fun progressSyncFor(account: SourceAccount): RemoteProgressSync? =
        if (isProgressSyncEnabled(account)) remote else null
}

private class FakePlayback : ProgressSyncPlayback {
    var currentBookId: String? = null
    var playing = false
    var moveResult: Result<Unit> = Result.success(Unit)
    val moves = mutableListOf<Triple<String, Long, String>>()

    override fun currentBookId(): String? = currentBookId

    override fun isActivelyPlaying(bookId: String): Boolean = currentBookId == bookId && playing

    override suspend fun moveToPositionPaused(
        bookId: String,
        positionMs: Long,
        cause: String,
        automatic: Boolean,
        expectedUpdatedAtMs: Long?,
    ): Result<Unit> {
        moves += Triple(bookId, positionMs, cause)
        return moveResult
    }
}

private class FakeProgressSyncRepository : ProgressSyncRepository {
    private val states = mutableMapOf<String, BookProgressSyncState>()
    private val flows = mutableMapOf<String, MutableStateFlow<BookProgressSyncState?>>()

    override fun observe(bookId: String): Flow<BookProgressSyncState?> = flowFor(bookId)

    override fun observePendingForAccount(connectionId: String): Flow<List<BookProgressSyncState>> =
        MutableStateFlow(states.values.filter { it.accountConnectionId == connectionId && it.pendingPush })

    override suspend fun state(bookId: String): BookProgressSyncState? = states[bookId]

    override suspend fun pendingForAccount(connectionId: String): List<BookProgressSyncState> =
        states.values.filter { it.accountConnectionId == connectionId && it.pendingPush }

    override suspend fun pendingConnectionIds(): List<String> =
        states.values.filter { it.pendingPush }.map { it.accountConnectionId }.distinct()

    override suspend fun markPendingPush(bookId: String, connectionId: String, localUpdatedAtMs: Long) {
        val existing = states[bookId] ?: BookProgressSyncState(
            bookId = bookId,
            accountConnectionId = connectionId,
            baseline = null,
            pendingPush = false,
            pendingLocalUpdatedAtMs = null,
            conflict = null,
            lastError = null,
        )
        update(bookId, existing.copy(pendingPush = true, pendingLocalUpdatedAtMs = localUpdatedAtMs, lastError = null))
    }

    override suspend fun recordSynced(
        bookId: String,
        connectionId: String,
        positionMs: Long,
        isComplete: Boolean,
        syncedAtMs: Long,
        pushedLocalUpdatedAtMs: Long?,
    ) {
        val existing = states[bookId] ?: BookProgressSyncState(
            bookId = bookId,
            accountConnectionId = connectionId,
            baseline = null,
            pendingPush = false,
            pendingLocalUpdatedAtMs = null,
            conflict = null,
            lastError = null,
        )
        val clearsPending = existing.pendingLocalUpdatedAtMs == pushedLocalUpdatedAtMs
        update(
            bookId,
            existing.copy(
                baseline = SyncBaseline(positionMs, isComplete, syncedAtMs),
                pendingPush = if (clearsPending) false else existing.pendingPush,
                pendingLocalUpdatedAtMs = if (clearsPending) null else existing.pendingLocalUpdatedAtMs,
                conflict = null,
                lastError = null,
            ),
        )
    }

    override suspend fun recordConflict(
        bookId: String,
        connectionId: String,
        remotePositionMs: Long,
        remoteIsComplete: Boolean,
        remoteUpdatedAtMs: Long,
    ) {
        val existing = states[bookId] ?: BookProgressSyncState(
            bookId = bookId,
            accountConnectionId = connectionId,
            baseline = null,
            pendingPush = false,
            pendingLocalUpdatedAtMs = null,
            conflict = null,
            lastError = null,
        )
        update(
            bookId,
            existing.copy(
                conflict = SyncConflict(0L, false, remotePositionMs, remoteIsComplete, remoteUpdatedAtMs),
                lastError = null,
            ),
        )
    }

    override suspend fun clearConflict(bookId: String) {
        states[bookId]?.let { update(bookId, it.copy(conflict = null)) }
    }

    override suspend fun clearPending(bookId: String) {
        states[bookId]?.let { update(bookId, it.copy(pendingPush = false, pendingLocalUpdatedAtMs = null)) }
    }

    override suspend fun recordError(bookId: String, message: String) {
        states[bookId]?.let { update(bookId, it.copy(lastError = message)) }
    }

    override suspend fun clearError(bookId: String) {
        states[bookId]?.let { update(bookId, it.copy(lastError = null)) }
    }

    override suspend fun cancelForAccount(connectionId: String) {
        states.filterValues { it.accountConnectionId == connectionId }.keys.forEach { bookId ->
            val current = states.getValue(bookId)
            update(
                bookId,
                current.copy(
                    pendingPush = false,
                    pendingLocalUpdatedAtMs = null,
                    conflict = null,
                    lastError = null,
                ),
            )
        }
    }

    override suspend fun deleteForAccount(connectionId: String) {
        states.filterValues { it.accountConnectionId == connectionId }.keys.forEach { bookId ->
            states.remove(bookId)
            flows[bookId]?.value = null
        }
    }

    private fun flowFor(bookId: String): MutableStateFlow<BookProgressSyncState?> =
        flows.getOrPut(bookId) { MutableStateFlow(states[bookId]) }

    private fun update(bookId: String, state: BookProgressSyncState) {
        states[bookId] = state
        flowFor(bookId).value = state
    }
}
