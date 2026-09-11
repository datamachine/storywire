package com.omnitome.playback

import com.omnitome.model.Book
import com.omnitome.model.BookPart
import com.omnitome.model.PlaybackProgress
import com.omnitome.model.PlaybackResource
import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.HistorySession
import com.omnitome.model.records.LayoutPart
import com.omnitome.model.records.MediaLayout
import com.omnitome.model.records.OperationStatus
import com.omnitome.model.records.RecordBook
import com.omnitome.model.records.RecordsRepository
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourcePartRef
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingPlayerTest {

    @Test
    fun persistencePrecedesDispatchAndMatchingCallbackFinalizesOnce() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(
            repository = repository,
            clock = FixedRecordingClock,
            idSupplier = { "generated" },
            scope = backgroundScope,
        )
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            operationTimeoutMs = 10_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()
        val operationId = "seek-operation"

        val result = backgroundScope.async {
            dispatcher.seek(
                RecordingSeekRequest.absolute(
                    operationId = operationId,
                    mediaItemIndex = 0,
                    positionMs = 2_000L,
                    cause = "scrub",
                ),
            )
        }
        runCurrent()
        assertEquals(listOf("persist-origin", "dispatch-seek"), trace)

        val origin = target.snapshot
        target.snapshot = target.snapshot.copy(offsetMs = 1_900L)
        val actual = target.snapshot
        dispatcher.onPositionDiscontinuity(origin, actual, "seek")
        dispatcher.onPositionDiscontinuity(origin, actual, "seek")
        runCurrent()

        assertTrue(result.await().isSuccess)
        assertEquals(listOf("persist-origin", "dispatch-seek", "persist-result"), trace)
        assertEquals(1, repository.completedEvents.count { it.id == operationId })
    }

    @Test
    fun recoveryOriginFailurePreventsPlayerDispatch() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace).apply { failPendingWrites = true }
        val coordinator = RecordingCoordinator(
            repository = repository,
            clock = FixedRecordingClock,
            scope = backgroundScope,
        )
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            operationTimeoutMs = 10_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val result = backgroundScope.async {
            dispatcher.seek(
                RecordingSeekRequest.absolute(
                    operationId = "restore-operation",
                    mediaItemIndex = 0,
                    positionMs = 5_000L,
                    cause = "restore",
                    recovery = true,
                ),
            )
        }
        advanceTimeBy(1_400L)
        runCurrent()

        assertTrue(result.await().isFailure)
        assertFalse(trace.contains("dispatch-seek"))
    }

    @Test
    fun ordinaryNavigationStillSucceedsWhenRecordingIsDegraded() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace).apply { failPendingWrites = true }
        val coordinator = RecordingCoordinator(
            repository = repository,
            clock = FixedRecordingClock,
            scope = backgroundScope,
        )
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            operationTimeoutMs = 10_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val result = backgroundScope.async {
            dispatcher.seek(
                RecordingSeekRequest.absolute("seek-operation", 0, 2_000L, "scrub"),
            )
        }
        advanceTimeBy(1_400L)
        runCurrent()
        assertTrue(trace.contains("dispatch-seek"))

        val origin = target.snapshot
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
        dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")
        advanceTimeBy(1_400L)
        runCurrent()

        assertTrue(result.await().isSuccess)
        assertTrue(coordinator.recordingDegraded.value)
    }

    @Test
    fun recoveryReportsFailureWhenItsObservedDestinationCannotBePersisted() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace).apply { failFinishWrites = true }
        val coordinator = RecordingCoordinator(
            repository = repository,
            clock = FixedRecordingClock,
            scope = backgroundScope,
        )
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            operationTimeoutMs = 10_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val result = backgroundScope.async {
            dispatcher.seek(
                RecordingSeekRequest.absolute(
                    operationId = "restore-operation",
                    mediaItemIndex = 0,
                    positionMs = 2_000L,
                    cause = "restore",
                    recovery = true,
                ),
            )
        }
        runCurrent()
        val origin = target.snapshot
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
        dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")
        advanceTimeBy(1_400L)
        runCurrent()

        assertTrue(result.await().isFailure)
        assertTrue(coordinator.recordingDegraded.value)
    }

    @Test
    fun staleMediaIdentityCannotCompleteAnInflightSeek() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            operationTimeoutMs = 1_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val result = backgroundScope.async {
            dispatcher.seek(
                RecordingSeekRequest.absolute("seek-operation", 0, 2_000L, "scrub"),
            )
        }
        runCurrent()
        dispatcher.onPositionDiscontinuity(
            target.snapshot,
            target.snapshot.copy(catalogBookId = "another-book", offsetMs = 2_000L),
            "seek",
        )
        advanceTimeBy(1_000L)
        runCurrent()

        assertTrue(result.await().isFailure)
        assertEquals(OperationStatus.FAILED, repository.events.single().status)
        assertEquals(0, repository.completedEvents.count { it.status == OperationStatus.COMPLETED })
    }

    @Test
    fun serviceSampleAdvancesTheDurableCheckpointWhilePlaybackRuns() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val clock = MutableRecordingClock()
        val coordinator = RecordingCoordinator(repository, clock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace).apply {
            snapshot = snapshot.copy(isPlaying = true, playWhenReady = true, offsetMs = 0L)
        }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, clock)
        dispatcher.load(book)
        dispatcher.observeCurrent()
        target.snapshot = target.snapshot.copy(offsetMs = 10_000L)
        clock.elapsed = 10_000L

        dispatcher.checkpointCurrent()

        assertEquals(10_000L, repository.events.last().actual?.wholeBookMs)
        assertEquals(10_000L, repository.appendProgress.last()?.positionMs)
    }

    private class FakeRecordingPlayerDispatch(
        book: Book,
        private val trace: MutableList<String>,
    ) : RecordingPlayerDispatch {
        var snapshot = RecordingPlayerSnapshot(
            catalogBookId = book.id,
            partId = book.parts.first().id,
            mediaItemIndex = 0,
            offsetMs = 1_000L,
            isPlaying = false,
            playWhenReady = false,
            buffering = false,
            ended = false,
        )

        override suspend fun snapshot(): RecordingPlayerSnapshot = snapshot

        override suspend fun resolve(request: RecordingSeekRequest): RecordingPlayerSnapshot =
            snapshot.copy(
                mediaItemIndex = requireNotNull(request.mediaItemIndex),
                partId = "part-${requireNotNull(request.mediaItemIndex) + 1}",
                offsetMs = requireNotNull(request.positionMs),
            )

        override suspend fun dispatch(request: RecordingSeekRequest) {
            trace += "dispatch-seek"
        }

        override suspend fun stopAndClear() = Unit
    }

    private class TraceRecordsRepository(
        private val trace: MutableList<String>,
    ) : RecordsRepository {
        val events = mutableListOf<HistoryEvent>()
        val completedEvents = mutableListOf<HistoryEvent>()
        val appendProgress = mutableListOf<PlaybackProgress?>()
        var failPendingWrites = false
        var failFinishWrites = false
        private val sessions = linkedMapOf<String, HistorySession>()
        private val bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
        private lateinit var recordBook: RecordBook

        override suspend fun attach(book: Book): RecordBook {
            recordBook = RecordBook(
                id = "record-book",
                catalogBookId = book.id,
                title = book.title,
                author = book.author,
                layout = MediaLayout.fromParts(book.parts.map { LayoutPart(it.id, it.durationMs) }),
            )
            return recordBook
        }

        override suspend fun putBookmark(bookmark: Bookmark): Bookmark = bookmark
        override suspend fun deleteBookmark(id: String): Bookmark? = null
        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> = bookmarks
        override suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession> =
            sessions.values.toList()
        override suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent> =
            events.filter { it.sessionId == sessionId }

        override suspend fun beginSession(session: HistorySession): Long {
            sessions.putIfAbsent(session.id, session)
            return 0L
        }

        override suspend fun append(
            event: HistoryEvent,
            generation: Long,
            progress: PlaybackProgress?,
        ): Boolean {
            if (failPendingWrites) throw IOException("storage unavailable")
            if (events.none { it.id == event.id }) {
                events += event
                appendProgress += progress
            }
            if (event.status == OperationStatus.PENDING) trace += "persist-origin"
            return true
        }

        override suspend fun finish(
            event: HistoryEvent,
            generation: Long,
            progress: PlaybackProgress?,
        ): Boolean {
            if (failFinishWrites) throw IOException("storage unavailable")
            val index = events.indexOfFirst { it.id == event.id }
            if (index < 0) return false
            events[index] = event
            completedEvents += event
            trace += "persist-result"
            return true
        }

        override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) {
            sessions[sessionId]?.let { sessions[sessionId] = it.copy(endedAtMs = atMs, interrupted = interrupted) }
        }

        override suspend fun interruptOpenSessions(atMs: Long) = Unit
        override suspend fun clearHistory(recordBookId: String): Long = 1L
        override suspend fun detach(catalogBookIds: Set<String>) = Unit
        override suspend fun retainedBooks(): List<RecordBook> = listOf(recordBook)
        override suspend fun deleteRecords(recordBookId: String) = Unit
    }

    private object FixedRecordingClock : RecordingClock {
        override fun nowMs(): Long = 1_000L
        override fun elapsedMs(): Long = 1_000L
    }

    private class MutableRecordingClock(
        var wall: Long = 1_000L,
        var elapsed: Long = 0L,
    ) : RecordingClock {
        override fun nowMs(): Long = wall
        override fun elapsedMs(): Long = elapsed
    }

    private companion object {
        fun fixtureBook(): Book {
            val ref = SourceBookRef(SourceAccount("connection", "user"), "library", "item")
            return Book(
                id = "catalog-book",
                title = "Book",
                author = "Author",
                seriesName = null,
                seriesPosition = null,
                description = null,
                cover = null,
                totalDurationMs = 120_000L,
                parts = listOf(
                    BookPart("part-1", "Part 1", 0, 60_000L, PlaybackResource.Source(SourcePartRef(ref, "audio-1"))),
                    BookPart("part-2", "Part 2", 1, 60_000L, PlaybackResource.Source(SourcePartRef(ref, "audio-2"))),
                ),
                chapters = emptyList(),
                progress = null,
                addedAtMs = 0L,
                lastPlayedAtMs = null,
                sourceRef = ref,
            )
        }
    }
}
