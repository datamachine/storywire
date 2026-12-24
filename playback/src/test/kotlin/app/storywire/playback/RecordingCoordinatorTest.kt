package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackProgress
import app.storywire.model.PlaybackResource
import app.storywire.model.records.Bookmark
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.RecordBook
import app.storywire.model.records.RecordsRepository
import app.storywire.model.records.SavedPosition
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingCoordinatorTest {
    @Test
    fun pauseAndResumeStayInOneListeningSession() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)

        fixture.coordinator.observe(playing(fixture.position(1_000L)))
        fixture.coordinator.observe(paused(fixture.position(2_000L)))
        fixture.coordinator.observe(playing(fixture.position(2_000L)))

        val recorded = fixture.repository.events
        val recordedSessions = fixture.repository.sessions
        assertEquals(listOf(EventKind.START, EventKind.PAUSE, EventKind.RESUME), recorded.map { it.kind })
        assertEquals(1, recordedSessions.size)
        assertFalse(recordedSessions.single().navigationOnly)
    }

    @Test
    fun bufferingDoesNotCreatePauseOrResumeEvents() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)

        fixture.coordinator.observe(playing(fixture.position(1_000L)))
        fixture.coordinator.observe(
            observation(fixture.position(1_100L), isPlaying = false, playWhenReady = true, buffering = true),
        )
        fixture.coordinator.observe(playing(fixture.position(1_200L)))

        val bufferingOnlyEvents = fixture.repository.events
        assertEquals(listOf(EventKind.START), bufferingOnlyEvents.map { it.kind })
    }

    @Test
    fun startupInterruptsPendingSeekAndOpenSession() = runTest {
        val repository = InMemoryRecordsRepository()
        val first = fixture(repository = repository, idPrefix = "first")
        first.coordinator.load(first.book)
        val pending = first.coordinator.prepareSeek(first.position(1_000L), first.position(8_000L), "scrub")

        val second = fixture(repository = repository, idPrefix = "second")
        second.coordinator.load(second.book)

        val reopenedPendingSeek = repository.events.single { it.id == pending.id }
        assertEquals(OperationStatus.INTERRUPTED, reopenedPendingSeek.status)
        assertTrue(repository.sessions.single { it.id == pending.sessionId }.interrupted)
    }

    @Test
    fun pausedSeekCreatesNavigationOnlyGroupWithoutListeningStart() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)

        fixture.coordinator.prepareSeek(fixture.position(0L), fixture.position(5_000L), "chapter")

        assertTrue(fixture.repository.sessions.single().navigationOnly)
        assertEquals(listOf(EventKind.SEEK), fixture.repository.events.map { it.kind })
        assertEquals(OperationStatus.PENDING, fixture.repository.events.single().status)
    }

    @Test
    fun checkpointRequiresTenElapsedSecondsAndAChangedPosition() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(0L)))

        fixture.clock.elapsed = 9_999L
        fixture.coordinator.checkpoint(fixture.position(9_999L))
        assertEquals(listOf(EventKind.START), fixture.repository.events.map { it.kind })

        fixture.clock.elapsed = 10_000L
        fixture.coordinator.checkpoint(fixture.position(10_000L))
        fixture.clock.elapsed = 20_000L
        fixture.coordinator.checkpoint(fixture.position(10_000L))

        assertEquals(listOf(EventKind.START, EventKind.CHECKPOINT), fixture.repository.events.map { it.kind })
    }

    @Test
    fun recoveryCheckpointPersistsResumeProgressInTheSameWrite() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(0L)))
        fixture.clock.elapsed = 10_000L

        fixture.coordinator.checkpoint(fixture.position(10_000L))

        val checkpointIndex = fixture.repository.events.indexOfLast { it.kind == EventKind.CHECKPOINT }
        assertEquals(fixture.progress(10_000L), fixture.repository.appendProgress[checkpointIndex])
    }

    @Test
    fun cadenceEnqueuesCheckpointWithoutManualSubmission() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(1_000L)))

        fixture.coordinator.observe(playing(fixture.position(2_000L)))
        fixture.clock.elapsed = 10_000L
        advanceTimeBy(10_000L)
        runCurrent()

        assertEquals(listOf(EventKind.START, EventKind.CHECKPOINT), fixture.repository.events.map { it.kind })
        assertEquals(2_000L, fixture.repository.events.last().actual?.wholeBookMs)
    }

    @Test
    fun lateCompletionAfterStopCannotFinalizePendingSeek() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(1_000L)))
        val pending = fixture.coordinator.prepareSeek(fixture.position(1_000L), fixture.position(5_000L), "skip")
        fixture.coordinator.observe(observation(fixture.position(1_000L), false, false, stopped = true))

        fixture.coordinator.completeSeek(pending.id, fixture.position(5_000L), fixture.progress(5_000L))

        assertEquals(OperationStatus.FAILED, fixture.repository.events.single { it.id == pending.id }.status)
        assertEquals(null, fixture.repository.finishProgress.single())
    }

    @Test
    fun terminalObservationInvalidatesNavigationSeekWhenNormalSessionCannotStart() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        val pending = fixture.coordinator.prepareSeek(fixture.position(0L), fixture.position(5_000L), "skip")
        fixture.repository.failBeginSessions = Int.MAX_VALUE
        fixture.coordinator.observe(playing(fixture.position(5_000L)))
        fixture.coordinator.observe(observation(fixture.position(5_000L), false, false, stopped = true))

        fixture.coordinator.completeSeek(pending.id, fixture.position(5_000L), fixture.progress(5_000L))

        assertEquals(OperationStatus.FAILED, fixture.repository.events.single { it.id == pending.id }.status)
        assertEquals(null, fixture.repository.finishProgress.single())
    }

    @Test
    fun completionRejectsProgressForDifferentDestination() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        val pending = fixture.coordinator.prepareSeek(fixture.position(1_000L), fixture.position(5_000L), "skip")

        fixture.coordinator.completeSeek(pending.id, fixture.position(5_000L), fixture.progress(4_000L))

        assertEquals(OperationStatus.PENDING, fixture.repository.events.single { it.id == pending.id }.status)
    }

    @Test
    fun sequenceOrdersEventsWhenWallClockMovesBackward() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.clock.wall = 2_000L
        fixture.coordinator.observe(playing(fixture.position(0L)))
        fixture.clock.wall = 1_000L
        fixture.coordinator.observe(paused(fixture.position(1_000L)))

        assertEquals(listOf(1L, 2L), fixture.repository.events.map { it.sequence })
        assertEquals(listOf(2_000L, 1_000L), fixture.repository.events.map { it.atMs })
    }

    @Test
    fun naturalPartTransitionDoesNotCreateSeekEvent() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)

        fixture.coordinator.observe(playing(fixture.position(59_900L, "part-1")))
        fixture.coordinator.observe(playing(fixture.position(60_000L, "part-2", 0L)))

        assertEquals(listOf(EventKind.START), fixture.repository.events.map { it.kind })
    }

    @Test
    fun suppressedPlaybackIsRecordedAsGenericInterruptionWhenNoReasonExists() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(0L)))

        fixture.coordinator.observe(
            observation(fixture.position(500L), isPlaying = false, playWhenReady = true),
        )

        assertEquals(EventKind.PAUSE, fixture.repository.events.last().kind)
        assertEquals("interruption", fixture.repository.events.last().reason)
    }

    @Test
    fun stoppedPlaybackEndsSessionAndNextPlayStartsAnother() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(0L)))
        fixture.coordinator.observe(
            observation(fixture.position(2_000L), isPlaying = false, playWhenReady = false, stopped = true),
        )
        fixture.coordinator.observe(playing(fixture.position(2_000L)))

        assertEquals(listOf(EventKind.START, EventKind.STOP, EventKind.START), fixture.repository.events.map { it.kind })
        assertEquals(2, fixture.repository.sessions.size)
        assertTrue(fixture.repository.sessions.first().endedAtMs != null)
    }

    @Test
    fun bookReplacementEndsOldSessionBeforeStartingNewBook() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(1_000L)))
        val replacement = fixtureBook("catalog-2")

        fixture.coordinator.load(replacement)
        val replacementRecord = fixture.repository.recordBookFor(replacement)
        fixture.coordinator.observe(playing(position(replacementRecord, 500L)))

        assertEquals(EventKind.STOP, fixture.repository.events[1].kind)
        assertEquals("book_replaced", fixture.repository.events[1].reason)
        assertEquals(EventKind.START, fixture.repository.events[2].kind)
        assertNotEquals(fixture.repository.events[0].sessionId, fixture.repository.events[2].sessionId)
    }

    @Test
    fun completionFinalizesOnlyTheMatchingPendingSeekAtObservedDestination() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(1_000L)))
        val pending = fixture.coordinator.prepareSeek(
            fixture.position(1_000L),
            fixture.position(20_000L),
            "scrub",
        )
        fixture.coordinator.observe(playing(fixture.position(19_000L)))
        fixture.coordinator.completeSeek("another-command", fixture.position(19_000L), fixture.progress(19_000L))
        assertEquals(OperationStatus.PENDING, fixture.repository.events.single { it.id == pending.id }.status)

        fixture.coordinator.completeSeek(pending.id, fixture.position(19_000L), fixture.progress(19_000L))

        val completed = fixture.repository.events.single { it.id == pending.id }
        assertEquals(OperationStatus.COMPLETED, completed.status)
        assertEquals(20_000L, completed.requested?.wholeBookMs)
        assertEquals(19_000L, completed.actual?.wholeBookMs)
        assertEquals(fixture.progress(19_000L), fixture.repository.finishProgress.single())
    }

    @Test
    fun failedCompletionWriteLeavesIntentPendingAndMarksRecordingDegraded() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        val pending = fixture.coordinator.prepareSeek(fixture.position(0L), fixture.position(2_000L), "skip")
        fixture.coordinator.observe(playing(fixture.position(2_000L)))
        fixture.repository.failFinishWrites = Int.MAX_VALUE

        val completion = asyncResult {
            fixture.coordinator.completeSeek(pending.id, fixture.position(2_000L), fixture.progress(2_000L))
        }
        advanceTimeBy(1_400L)
        runCurrent()
        completion.await()

        assertEquals(OperationStatus.PENDING, fixture.repository.events.single { it.id == pending.id }.status)
        assertTrue(fixture.coordinator.recordingDegraded.value)
        assertEquals(4, fixture.repository.finishAttempts)
    }

    @Test
    fun aSuccessfulDurableWriteClearsDegradedState() = runTest {
        val fixture = fixture()
        fixture.repository.failAppendWrites = 1
        fixture.coordinator.load(fixture.book)

        val start = asyncResult { fixture.coordinator.observe(playing(fixture.position(0L))) }
        advanceTimeBy(100L)
        runCurrent()
        start.await()

        assertFalse(fixture.coordinator.recordingDegraded.value)
        assertEquals(2, fixture.repository.appendAttempts)
    }

    @Test
    fun recoveryDoesNotDispatchWhenItsOriginCannotBePersisted() = runTest {
        val fixture = fixture()
        fixture.repository.failAppendWrites = Int.MAX_VALUE
        fixture.coordinator.load(fixture.book)

        val result = asyncResult {
            runCatching {
                fixture.coordinator.prepareSeek(
                    fixture.position(1_000L),
                    fixture.position(5_000L),
                    "restore",
                    recovery = true,
                )
            }
        }
        advanceTimeBy(1_400L)
        runCurrent()

        assertTrue(result.await().isFailure)
        assertTrue(fixture.coordinator.recordingDegraded.value)
        assertEquals(4, fixture.repository.appendAttempts)
    }

    @Test
    fun ordinaryNavigationCanContinueWhenIntentPersistenceFails() = runTest {
        val fixture = fixture()
        fixture.repository.failAppendWrites = Int.MAX_VALUE
        fixture.coordinator.load(fixture.book)

        val result = asyncResult {
            fixture.coordinator.prepareSeek(fixture.position(1_000L), fixture.position(5_000L), "skip")
        }
        advanceTimeBy(1_400L)
        runCurrent()

        assertEquals(OperationStatus.PENDING, result.await().status)
        assertTrue(fixture.coordinator.recordingDegraded.value)
    }

    @Test
    fun failedSeekFinalizesItsOwnIntentWithoutDestination() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        val pending = fixture.coordinator.prepareSeek(fixture.position(0L), fixture.position(4_000L), "chapter")

        fixture.coordinator.failSeek(pending.id, "player_rejected")

        val failed = fixture.repository.events.single { it.id == pending.id }
        assertEquals(OperationStatus.FAILED, failed.status)
        assertNull(failed.actual)
        assertEquals("player_rejected", failed.reason)
    }

    @Test
    fun clearingHistoryRejectsOldGenerationCallbacksAndStartsFreshBoundaryWhilePlaying() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        fixture.coordinator.observe(playing(fixture.position(1_000L)))
        val pending = fixture.coordinator.prepareSeek(fixture.position(1_000L), fixture.position(5_000L), "skip")

        fixture.coordinator.clearHistory(fixture.recordBook.id)
        fixture.coordinator.completeSeek(pending.id, fixture.position(5_000L), fixture.progress(5_000L))

        assertEquals(listOf(EventKind.START), fixture.repository.events.map { it.kind })
        assertEquals(1, fixture.repository.sessions.size)
        assertNotEquals(pending.sessionId, fixture.repository.sessions.single().id)
    }

    @Test
    fun explicitCompletionUsesRecoveryProgressInTheSameFinishWrite() = runTest {
        val fixture = fixture()
        fixture.coordinator.load(fixture.book)
        val pending = fixture.coordinator.prepareSeek(
            fixture.position(5_000L),
            fixture.position(2_000L),
            "restore",
            recovery = true,
        )
        val progress = fixture.progress(2_000L).copy(isComplete = false)
        fixture.coordinator.observe(paused(fixture.position(2_000L)))

        fixture.coordinator.completeSeek(pending.id, fixture.position(2_000L), progress)

        assertEquals(progress, fixture.repository.finishProgress.single())
        assertEquals(EventKind.RECOVERY, fixture.repository.events.single().kind)
    }

    private fun TestScope.fixture(
        repository: InMemoryRecordsRepository = InMemoryRecordsRepository(),
        idPrefix: String = "id",
    ): Fixture {
        val clock = DeterministicClock()
        var nextId = 0
        val book = fixtureBook("catalog-1")
        val recordBook = repository.recordBookFor(book)
        return Fixture(
            repository = repository,
            clock = clock,
            book = book,
            recordBook = recordBook,
            coordinator = RecordingCoordinator(
                repository = repository,
                clock = clock,
                idSupplier = { "$idPrefix-${++nextId}" },
                scope = backgroundScope,
            ),
        )
    }

    private data class Fixture(
        val repository: InMemoryRecordsRepository,
        val clock: DeterministicClock,
        val book: Book,
        val recordBook: RecordBook,
        val coordinator: RecordingCoordinator,
    ) {
        fun position(wholeMs: Long, partId: String = "part-1", offsetMs: Long = wholeMs) =
            position(recordBook, wholeMs, partId, offsetMs)

        fun progress(wholeMs: Long) = PlaybackProgress(
            bookId = book.id,
            positionMs = wholeMs,
            durationMs = book.totalDurationMs,
            isComplete = false,
            updatedAtMs = clock.wall,
            partIndex = if (wholeMs < 60_000L) 0 else 1,
            partPositionMs = if (wholeMs < 60_000L) wholeMs else wholeMs - 60_000L,
        )
    }

    private fun <T> TestScope.asyncResult(block: suspend () -> T) =
        backgroundScope.async { block() }

    private class DeterministicClock(
        var wall: Long = 1_000L,
        var elapsed: Long = 0L,
    ) : RecordingClock {
        override fun nowMs(): Long = wall
        override fun elapsedMs(): Long = elapsed
    }

    private class InMemoryRecordsRepository : RecordsRepository {
        val sessions = mutableListOf<HistorySession>()
        val events = mutableListOf<HistoryEvent>()
        val appendProgress = mutableListOf<PlaybackProgress?>()
        val finishProgress = mutableListOf<PlaybackProgress?>()
        var generation = 0L
        var failAppendWrites = 0
        var failFinishWrites = 0
        var failBeginSessions = 0
        var appendAttempts = 0
        var finishAttempts = 0
        private val recordsByCatalog = linkedMapOf<String, RecordBook>()
        private val bookmarks = linkedMapOf<String, MutableStateFlow<List<Bookmark>>>()

        fun recordBookFor(book: Book): RecordBook = recordsByCatalog.getOrPut(book.id) {
            val layout = MediaLayout.fromParts(book.parts.map { LayoutPart(it.id, it.durationMs) })
            RecordBook("record-${book.id}", book.id, book.title, book.author, layout)
        }

        override suspend fun attach(book: Book): RecordBook = recordBookFor(book)

        override suspend fun putBookmark(bookmark: Bookmark): Bookmark {
            val flow = bookmarks.getOrPut(bookmark.position.recordBookId) { MutableStateFlow(emptyList()) }
            flow.value = flow.value.filterNot { it.id == bookmark.id } + bookmark
            return bookmark
        }

        override suspend fun deleteBookmark(id: String): Bookmark? {
            bookmarks.values.forEach { flow ->
                val found = flow.value.firstOrNull { it.id == id } ?: return@forEach
                flow.value = flow.value - found
                return found
            }
            return null
        }

        override fun bookmarks(recordBookId: String): Flow<List<Bookmark>> =
            bookmarks.getOrPut(recordBookId) { MutableStateFlow(emptyList()) }

        override suspend fun sessions(recordBookId: String, before: Long?, limit: Int): List<HistorySession> =
            sessions.filter { it.recordBookId == recordBookId }
                .filter { before == null || it.sessionOrdinal < before }
                .take(limit)

        override suspend fun events(sessionId: String, afterSequence: Long, limit: Int): List<HistoryEvent> =
            events.filter { it.sessionId == sessionId && it.sequence > afterSequence }.take(limit)

        override suspend fun beginSession(session: HistorySession): Long {
            if (failBeginSessions > 0) {
                failBeginSessions--
                throw IOException("begin unavailable")
            }
            if (sessions.none { it.id == session.id }) sessions += session.copy(sessionOrdinal = sessions.size + 1L)
            return generation
        }

        override suspend fun append(
            event: HistoryEvent,
            generation: Long,
            progress: PlaybackProgress?,
        ): Boolean {
            appendAttempts++
            if (failAppendWrites > 0) {
                failAppendWrites--
                throw IOException("append unavailable")
            }
            if (generation != this.generation) return false
            if (events.none { it.id == event.id }) {
                events += event
                appendProgress += progress
            }
            return true
        }

        override suspend fun finish(
            event: HistoryEvent,
            generation: Long,
            progress: PlaybackProgress?,
        ): Boolean {
            finishAttempts++
            if (failFinishWrites > 0) {
                failFinishWrites--
                throw IOException("finish unavailable")
            }
            if (generation != this.generation) return false
            val index = events.indexOfFirst { it.id == event.id }
            if (index < 0 || events[index].status != OperationStatus.PENDING) return false
            events[index] = event
            finishProgress += progress
            return true
        }

        override suspend fun endSession(sessionId: String, atMs: Long, interrupted: Boolean) {
            val index = sessions.indexOfFirst { it.id == sessionId }
            if (index >= 0) sessions[index] = sessions[index].copy(endedAtMs = atMs, interrupted = interrupted)
        }

        override suspend fun interruptOpenSessions(atMs: Long) {
            sessions.indices.forEach { index ->
                if (sessions[index].endedAtMs == null) {
                    sessions[index] = sessions[index].copy(endedAtMs = atMs, interrupted = true)
                }
            }
            events.indices.forEach { index ->
                if (events[index].status == OperationStatus.PENDING) {
                    events[index] = events[index].copy(status = OperationStatus.INTERRUPTED)
                }
            }
        }

        override suspend fun clearHistory(recordBookId: String): Long {
            generation++
            val sessionIds = sessions.filter { it.recordBookId == recordBookId }.mapTo(mutableSetOf()) { it.id }
            sessions.removeAll { it.recordBookId == recordBookId }
            events.removeAll { it.sessionId in sessionIds }
            return generation
        }

        override suspend fun detach(catalogBookIds: Set<String>) = Unit

        override suspend fun retainedBooks(): List<RecordBook> = recordsByCatalog.values.toList()

        override suspend fun deleteRecords(recordBookId: String) {
            recordsByCatalog.entries.removeAll { it.value.id == recordBookId }
        }
    }

    private companion object {
        fun fixtureBook(id: String): Book {
            val sourceBook = SourceBookRef(SourceAccount("connection", "user"), "library", id)
            val parts = listOf(
                BookPart("part-1", "Part 1", 0, 60_000L, PlaybackResource.Source(SourcePartRef(sourceBook, "$id-1"))),
                BookPart("part-2", "Part 2", 1, 60_000L, PlaybackResource.Source(SourcePartRef(sourceBook, "$id-2"))),
            )
            return Book(
                id = id,
                title = id,
                author = null,
                seriesName = null,
                seriesPosition = null,
                description = null,
                cover = null,
                totalDurationMs = 120_000L,
                parts = parts,
                chapters = emptyList(),
                progress = null,
                addedAtMs = 0L,
                lastPlayedAtMs = null,
                sourceRef = sourceBook,
            )
        }

        fun position(
            book: RecordBook,
            wholeMs: Long,
            partId: String = "part-1",
            offsetMs: Long = wholeMs,
        ) = SavedPosition(book.id, partId, offsetMs, wholeMs, book.layout.revision)

        fun observation(
            position: SavedPosition,
            isPlaying: Boolean,
            playWhenReady: Boolean,
            buffering: Boolean = false,
            ended: Boolean = false,
            stopped: Boolean = false,
            reason: String? = null,
        ) = PlaybackObservation(position, isPlaying, playWhenReady, buffering, ended, stopped, reason)

        fun playing(position: SavedPosition) = observation(position, true, true)

        fun paused(position: SavedPosition) = observation(position, false, false)
    }
}
