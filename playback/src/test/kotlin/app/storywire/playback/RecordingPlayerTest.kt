package app.storywire.playback

import androidx.media3.common.C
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
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    fun forwardResolutionClampsAtThePinnedPlayerDuration() {
        val resolved = resolveRecordingSeek(
            RecordingSeekRequest("forward", RecordingSeekKind.FORWARD, cause = "skip"),
            navigationState(currentIndex = 4, currentPositionMs = 59_000L, durationMs = 60_000L),
        )

        assertEquals(4, resolved?.mediaItemIndex)
        assertEquals(60_000L, resolved?.offsetMs)
    }

    @Test
    fun forwardResolutionLeavesUnknownDurationUnclamped() {
        val resolved = resolveRecordingSeek(
            RecordingSeekRequest("forward", RecordingSeekKind.FORWARD, cause = "skip"),
            navigationState(currentIndex = 4, currentPositionMs = 59_000L),
        )

        assertEquals(69_000L, resolved?.offsetMs)
    }

    @Test
    fun previousAndNextResolutionUseTimelineNavigationIndexes() {
        val state = navigationState(
            currentIndex = 4,
            currentPositionMs = 500L,
            previousIndex = 1,
            nextIndex = 7,
        )

        val previous = resolveRecordingSeek(
            RecordingSeekRequest("previous", RecordingSeekKind.PREVIOUS_MEDIA_ITEM, cause = "previous"),
            state,
        )
        val next = resolveRecordingSeek(
            RecordingSeekRequest("next", RecordingSeekKind.NEXT_MEDIA_ITEM, cause = "next"),
            state,
        )

        assertEquals(1, previous?.mediaItemIndex)
        assertEquals(7, next?.mediaItemIndex)
    }

    @Test
    fun previousResolutionUsesTheInclusiveMedia3Threshold() {
        val resolved = resolveRecordingSeek(
            RecordingSeekRequest("previous", RecordingSeekKind.PREVIOUS, cause = "previous"),
            navigationState(
                currentIndex = 4,
                currentPositionMs = 3_000L,
                previousIndex = 1,
            ),
        )

        assertEquals(1, resolved?.mediaItemIndex)
        assertEquals(0L, resolved?.offsetMs)
    }

    @Test
    fun staleServerSeekDoesNotRecordOrDispatch() = runTest {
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
            clock = FixedRecordingClock,
            operationTimeoutMs = 10_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()
        val result = dispatcher.seek(
            RecordingSeekRequest.absolute("server", 0, 2_000L, "server_sync"),
        ) { false }

        assertTrue(result.isFailure)
        assertTrue(trace.isEmpty())
    }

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
            clock = FixedRecordingClock,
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
    fun completedNavigationCanUndoThroughTheSameSerializedBoundary() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val undoPolicy = UndoPolicy()
        val target = FakeRecordingPlayerDispatch(book, trace).apply {
            snapshot = snapshot.copy(isPlaying = true, playWhenReady = true)
        }
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            clock = FixedRecordingClock,
            operationTimeoutMs = 10_000L,
            undoPolicy = undoPolicy,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val original = target.snapshot
        val seek = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("seek-operation", 0, 2_000L, "skip"))
        }
        runCurrent()
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L, isPlaying = true, playWhenReady = true)
        dispatcher.onPositionDiscontinuity(original, target.snapshot, "seek")
        assertTrue(seek.await().isSuccess)

        val recovery = backgroundScope.async { dispatcher.undo("undo-operation") }
        runCurrent()
        val recoveryOrigin = target.snapshot
        target.snapshot = target.snapshot.copy(
            catalogBookId = original.catalogBookId,
            partId = original.partId,
            mediaItemIndex = original.mediaItemIndex,
            offsetMs = original.offsetMs,
            isPlaying = true,
            playWhenReady = true,
        )
        dispatcher.onPositionDiscontinuity(recoveryOrigin, target.snapshot, "seek")

        val recoveryResult = recovery.await()
        assertTrue(recoveryResult.isSuccess)
        val recoveryEvent = repository.completedEvents.single { it.id == "undo-operation" }
        assertEquals(app.storywire.model.records.EventKind.RECOVERY, recoveryEvent.kind)
        assertEquals("seek-operation", recoveryEvent.relatedEventId)
        assertEquals(2_000L, recoveryEvent.origin.offsetMs)
        assertEquals(1_000L, recoveryEvent.requested?.offsetMs)
        assertEquals(1_000L, recoveryEvent.actual?.offsetMs)
        assertEquals(listOf("persist-origin", "dispatch-seek", "persist-result", "persist-origin", "dispatch-seek", "persist-result"), trace)
        assertTrue(target.playingStates.last())
        assertTrue(dispatcher.undo("second-undo").isFailure)
    }

    @Test
    fun completedSkipNavigationsGroupOneUndoTargetWithTheFirstOrigin() = runTest {
        val repository = TraceRecordsRepository(mutableListOf())
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val policy = UndoPolicy()
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, mutableListOf())
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock, undoPolicy = policy)
        dispatcher.load(book)
        dispatcher.observeCurrent()

        suspend fun completeSkip(id: String, destination: Long) {
            val origin = target.snapshot
            val seek = backgroundScope.async {
                dispatcher.seek(RecordingSeekRequest.absolute(id, 0, destination, "skip"))
            }
            runCurrent()
            target.snapshot = target.snapshot.copy(offsetMs = destination)
            dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")
            assertTrue(seek.await().isSuccess)
        }

        completeSkip("first-skip", 2_000L)
        completeSkip("second-skip", 3_000L)

        val grouped = policy.liveTarget(FixedRecordingClock.elapsedMs())
        assertEquals(1_000L, grouped?.origin?.offsetMs)
        assertEquals("first-skip", grouped?.groupId)
        assertEquals("second-skip", grouped?.eventId)
    }

    @Test
    fun completedExternalSeekPublishesOneNavigationFeedbackEvent() = runTest {
        val repository = TraceRecordsRepository(mutableListOf())
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, mutableListOf()).apply {
            snapshot = snapshot.copy(isPlaying = true, playWhenReady = true)
        }
        val events = mutableListOf<PlaybackNavigationEvent>()
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            clock = FixedRecordingClock,
            onNavigationCompleted = events::add,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val origin = target.snapshot
        val seek = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("external-operation", 0, 2_000L, "external_seek"))
        }
        runCurrent()
        val callbackActual = target.snapshot.copy(offsetMs = 2_000L)
        // Media3 can advance/adjust the player before the persistence snapshot is taken. The
        // bridge must use that same latest snapshot as the durable completion coordinate.
        target.snapshot = target.snapshot.copy(offsetMs = 2_300L)
        dispatcher.onPositionDiscontinuity(origin, callbackActual, "seek")

        assertTrue(seek.await().isSuccess)
        assertEquals(1, events.size)
        assertEquals("catalog-book", events.single().bookId)
        assertEquals("external_seek", events.single().cause)
        assertEquals(2_300L, events.single().partPositionMs)
        assertTrue(events.single().wasPlaying)
    }

    @Test
    fun appOriginatedSeekDoesNotPublishExternalNavigationBridgeEvent() = runTest {
        val repository = TraceRecordsRepository(mutableListOf())
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, mutableListOf())
        val events = mutableListOf<PlaybackNavigationEvent>()
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            clock = FixedRecordingClock,
            onNavigationCompleted = events::add,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val origin = target.snapshot
        val seek = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("app-operation", 0, 2_000L, "skip"))
        }
        runCurrent()
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
        dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")

        assertTrue(seek.await().isSuccess)
        assertTrue(events.isEmpty())
    }

    @Test
    fun stopAndClearHistoryInvalidateUndoTargets() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val policy = UndoPolicy()
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock, undoPolicy = policy)
        dispatcher.load(book)
        dispatcher.observeCurrent()

        policy.onSeek(completedEvent("manual", "record-book", 1_000L), "skip", 1_000L, 8_000L)
        dispatcher.clearHistory("record-book")
        assertEquals(null, policy.liveTarget(FixedRecordingClock.elapsedMs()))

        policy.onSeek(completedEvent("manual-2", "record-book", 1_000L), "skip", 1_000L, 8_000L)
        dispatcher.stopAndFlush(clearPlayer = false)
        assertEquals(null, policy.liveTarget(FixedRecordingClock.elapsedMs()))

        val secondBook = book.copy(id = "catalog-book-2")
        dispatcher.load(book)
        policy.onSeek(completedEvent("manual-3", "record-book", 1_000L), "skip", 1_000L, 8_000L)
        target.replacementCatalogBookId = secondBook.id
        dispatcher.replaceBook(secondBook, emptyList(), 0, 0L, 1f, false)
        assertEquals(null, policy.liveTarget(FixedRecordingClock.elapsedMs()))
    }

    @Test
    fun failedUndoDispatchAndTimeoutKeepTheTargetRecoverable() = runTest {
        suspend fun runFailure(failDispatch: Boolean): UndoTarget? {
            val repository = TraceRecordsRepository(mutableListOf())
            val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
            val policy = UndoPolicy()
            val book = fixtureBook()
            val target = FakeRecordingPlayerDispatch(book, mutableListOf())
            val dispatcher = RecordingNavigationDispatcher(
                coordinator,
                target,
                backgroundScope,
                FixedRecordingClock,
                operationTimeoutMs = if (failDispatch) 1_000L else 10L,
                undoPolicy = policy,
            )
            dispatcher.load(book)
            dispatcher.observeCurrent()
            val origin = target.snapshot
            val seek = backgroundScope.async {
                dispatcher.seek(RecordingSeekRequest.absolute("seek", 0, 2_000L, "scrub"))
            }
            runCurrent()
            target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
            dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")
            assertTrue(seek.await().isSuccess)
            target.failDispatch = failDispatch
            val undo = backgroundScope.async { dispatcher.undo("undo") }
            runCurrent()
            if (!failDispatch) advanceTimeBy(10L)
            runCurrent()
            assertTrue(undo.await().isFailure)
            return policy.liveTarget(FixedRecordingClock.elapsedMs())
        }

        assertEquals("seek", runFailure(failDispatch = true)?.eventId)
        assertEquals("seek", runFailure(failDispatch = false)?.eventId)
    }

    @Test
    fun staleCallbackDuringUndoCannotCompleteRecovery() = runTest {
        val repository = TraceRecordsRepository(mutableListOf())
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val policy = UndoPolicy()
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, mutableListOf())
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock, undoPolicy = policy, operationTimeoutMs = 1_000L)
        dispatcher.load(book)
        dispatcher.observeCurrent()
        val original = target.snapshot
        val seek = backgroundScope.async { dispatcher.seek(RecordingSeekRequest.absolute("seek", 0, 2_000L, "scrub")) }
        runCurrent()
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
        dispatcher.onPositionDiscontinuity(original, target.snapshot, "seek")
        assertTrue(seek.await().isSuccess)

        val undo = backgroundScope.async { dispatcher.undo("undo") }
        runCurrent()
        val recoveryOrigin = target.snapshot
        dispatcher.onPositionDiscontinuity(original, original.copy(offsetMs = 1_000L), "seek", dispatchGeneration = 1L)
        runCurrent()
        assertFalse(undo.isCompleted)
        target.snapshot = target.snapshot.copy(offsetMs = 1_000L)
        dispatcher.onPositionDiscontinuity(recoveryOrigin, target.snapshot, "seek")
        assertTrue(undo.await().isSuccess)
    }

    @Test
    fun undoRestoresPausedTransportState() = runTest {
        val repository = TraceRecordsRepository(mutableListOf())
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val policy = UndoPolicy()
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, mutableListOf())
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock, undoPolicy = policy, operationTimeoutMs = 1_000L)
        dispatcher.load(book)
        dispatcher.observeCurrent()
        val origin = target.snapshot.copy(isPlaying = false, playWhenReady = false)
        target.snapshot = origin
        val seek = backgroundScope.async { dispatcher.seek(RecordingSeekRequest.absolute("seek", 0, 2_000L, "part")) }
        runCurrent()
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
        dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")
        assertTrue(seek.await().isSuccess)
        val undo = backgroundScope.async { dispatcher.undo("undo") }
        runCurrent()
        val recoveryOrigin = target.snapshot
        target.snapshot = target.snapshot.copy(offsetMs = 1_000L)
        dispatcher.onPositionDiscontinuity(recoveryOrigin, target.snapshot, "seek")
        assertTrue(undo.await().isSuccess)
        assertFalse(target.playingStates.last())
    }

    @Test
    fun failedUndoDestinationKeepsTheUnconsumedTargetAvailable() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val undoPolicy = UndoPolicy()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            clock = FixedRecordingClock,
            undoPolicy = undoPolicy,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()
        val origin = target.snapshot
        val seek = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("seek-operation", 0, 2_000L, "scrub"))
        }
        runCurrent()
        target.snapshot = target.snapshot.copy(offsetMs = 2_000L)
        dispatcher.onPositionDiscontinuity(origin, target.snapshot, "seek")
        assertTrue(seek.await().isSuccess)

        target.failResolve = true
        assertTrue(dispatcher.undo("undo-operation").isFailure)
        assertEquals("seek-operation", undoPolicy.liveTarget(FixedRecordingClock.elapsedMs())?.eventId)
        assertEquals(listOf("persist-origin", "dispatch-seek", "persist-result"), trace)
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
            clock = FixedRecordingClock,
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
    fun staleSamePartCallbackCannotCompleteTheNextSeekGeneration() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            clock = FixedRecordingClock,
            operationTimeoutMs = 1_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val firstOrigin = target.snapshot
        val first = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("first", 0, 2_000L, "scrub"))
        }
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(first.await().isFailure)

        val secondOrigin = target.snapshot
        val second = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("second", 0, 5_000L, "scrub"))
        }
        runCurrent()

        dispatcher.onPositionDiscontinuity(
            firstOrigin,
            firstOrigin.copy(offsetMs = 2_000L, dispatchGeneration = 1L),
            "seek",
        )
        runCurrent()
        assertFalse(second.isCompleted)

        val secondActual = secondOrigin.copy(offsetMs = 5_000L, dispatchGeneration = 2L)
        dispatcher.onPositionDiscontinuity(secondOrigin, secondActual, "seek")
        runCurrent()

        assertTrue(second.await().isSuccess)
        assertEquals(1, repository.completedEvents.count { it.id == "second" })
    }

    @Test
    fun callbackDuringDispatchCannotCompleteBeforeItsGenerationIsReserved() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace)
        val dispatcher = RecordingNavigationDispatcher(
            coordinator = coordinator,
            target = target,
            scope = backgroundScope,
            clock = FixedRecordingClock,
            operationTimeoutMs = 1_000L,
        )
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val firstOrigin = target.snapshot
        var dispatchCount = 0
        target.onDispatch = {
            dispatchCount += 1
            if (dispatchCount == 2) {
                dispatcher.onPositionDiscontinuity(
                    firstOrigin,
                    firstOrigin.copy(offsetMs = 2_000L, dispatchGeneration = 1L),
                    "seek",
                )
            }
        }

        val first = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("first", 0, 2_000L, "scrub"))
        }
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(first.await().isFailure)

        val secondOrigin = target.snapshot
        val second = backgroundScope.async {
            dispatcher.seek(RecordingSeekRequest.absolute("second", 0, 5_000L, "scrub"))
        }
        runCurrent()

        assertFalse(second.isCompleted)
        dispatcher.onPositionDiscontinuity(
            secondOrigin,
            secondOrigin.copy(offsetMs = 5_000L, dispatchGeneration = 2L),
            "seek",
        )
        runCurrent()

        assertTrue(second.await().isSuccess)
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

    @Test
    fun emptyServiceTeardownNeverQueriesTheBlockedPlayerLooper() = runTest {
        val trace = mutableListOf<String>()
        val coordinator = RecordingCoordinator(TraceRecordsRepository(trace), FixedRecordingClock, scope = backgroundScope)
        val target = FakeRecordingPlayerDispatch(fixtureBook(), trace).apply { failSnapshots = true }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock)

        dispatcher.stopAndFlush(snapshot = null, clearPlayer = false)
        assertEquals(null, dispatcher.currentBook())
    }

    @Test
    fun stopAndFlushUsesThePreCapturedSnapshotWhenPlayerLooperIsUnavailable() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val book = fixtureBook()
        val target = FakeRecordingPlayerDispatch(book, trace).apply {
            snapshot = snapshot.copy(isPlaying = true, playWhenReady = true, offsetMs = 9_000L)
        }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock)
        dispatcher.load(book)
        dispatcher.observeCurrent()

        val captured = target.snapshot
        target.failSnapshots = true
        dispatcher.stopAndFlush(snapshot = captured, clearPlayer = false)

        val terminal = repository.events.last()
        assertEquals(OperationStatus.COMPLETED, terminal.status)
        assertEquals(9_000L, terminal.actual?.wholeBookMs)
        assertEquals(9_000L, repository.appendProgress.last()?.positionMs)
    }

    @Test
    fun replacementFlushesOutgoingPositionBeforeInstallingNewIdentity() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val first = fixtureBook().copy(id = "catalog-1")
        val second = fixtureBook().copy(id = "catalog-2")
        val target = FakeRecordingPlayerDispatch(first, trace).apply {
            replacementCatalogBookId = second.id
            snapshot = snapshot.copy(isPlaying = true, playWhenReady = true, offsetMs = 37_000L)
        }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock)
        dispatcher.load(first)
        dispatcher.observeCurrent()

        dispatcher.replaceBook(
            second,
            emptyList(),
            startIndex = 0,
            startPositionMs = 0L,
            speed = 1f,
            startPlaying = true,
        )

        val stop = repository.events.first { it.kind == app.storywire.model.records.EventKind.STOP }
        assertEquals(37_000L, stop.actual?.wholeBookMs)
        assertEquals("catalog-2", dispatcher.currentBook()?.id)
        assertEquals(listOf("replace-playlist", "persist-stop"), trace.takeLast(2))
    }

    @Test
    fun concurrentReplacementsLeaveOneCompleteFinalIdentity() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val first = fixtureBook().copy(id = "catalog-1")
        val second = fixtureBook().copy(id = "catalog-2")
        val third = fixtureBook().copy(id = "catalog-3")
        val target = FakeRecordingPlayerDispatch(first, trace).apply {
            replacementCatalogBookIds.addLast(second.id)
            replacementCatalogBookIds.addLast(third.id)
        }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock)
        dispatcher.load(first)
        dispatcher.observeCurrent()

        listOf(second, third).map { book ->
            backgroundScope.async {
                dispatcher.replaceBook(book, emptyList(), 0, 0L, 1f, false)
            }
        }.awaitAll()

        assertEquals(third.id, dispatcher.currentBook()?.id)
        assertEquals(third.id, target.snapshot.catalogBookId)
        assertEquals(2, trace.count { it == "replace-playlist" })
    }

    @Test
    fun failedPlaylistReplacementPreservesOutgoingIdentityAndRecording() = runTest {
        val trace = mutableListOf<String>()
        val repository = TraceRecordsRepository(trace)
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val first = fixtureBook().copy(id = "catalog-1")
        val second = fixtureBook().copy(id = "catalog-2")
        val target = FakeRecordingPlayerDispatch(first, trace).apply {
            failPlaylistReplacement = true
        }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock)
        dispatcher.load(first)
        dispatcher.observeCurrent()

        val failure = runCatching {
            dispatcher.replaceBook(second, emptyList(), 0, 0L, 1f, false)
        }.exceptionOrNull()
        assertTrue(failure is RuntimeException)

        assertEquals(first.id, dispatcher.currentBook()?.id)
        assertEquals(first.id, target.snapshot.catalogBookId)
        assertTrue(repository.events.none { it.kind == app.storywire.model.records.EventKind.STOP })
    }

    @Test
    fun bookReplacementReturnsAuthoritativeDestinationAndPreNavigationTransportState() = runTest {
        val repository = TraceRecordsRepository(mutableListOf())
        val coordinator = RecordingCoordinator(repository, FixedRecordingClock, scope = backgroundScope)
        val first = fixtureBook().copy(id = "catalog-1")
        val second = fixtureBook().copy(id = "catalog-2")
        val target = FakeRecordingPlayerDispatch(first, mutableListOf()).apply {
            snapshot = snapshot.copy(isPlaying = true, playWhenReady = true)
            replacementCatalogBookId = second.id
        }
        val dispatcher = RecordingNavigationDispatcher(coordinator, target, backgroundScope, FixedRecordingClock)
        dispatcher.load(first)
        dispatcher.observeCurrent()

        val result = dispatcher.replaceBook(second, emptyList(), 0, 2_500L, 1f, false)

        assertEquals("catalog-2", result.destination.catalogBookId)
        assertEquals(2_500L, result.destination.offsetMs)
        assertEquals(true, result.wasPlaying)
        assertEquals("record-book", result.recordBook.id)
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
        var failSnapshots = false
        var failResolve = false
        var failDispatch = false
        var onDispatch: (() -> Unit)? = null
        val playingStates = mutableListOf<Boolean>()
        var replacementCatalogBookId: String? = null
        val replacementCatalogBookIds = ArrayDeque<String>()
        var failPlaylistReplacement = false

        override suspend fun snapshot(): RecordingPlayerSnapshot {
            check(!failSnapshots) { "player looper is unavailable" }
            return snapshot
        }

        override suspend fun resolve(request: RecordingSeekRequest): RecordingPlayerSnapshot {
            check(!failResolve) { "seek destination unavailable" }
            return snapshot.copy(
                mediaItemIndex = requireNotNull(request.mediaItemIndex),
                partId = "part-${requireNotNull(request.mediaItemIndex) + 1}",
                offsetMs = requireNotNull(request.positionMs),
            )
        }

        override suspend fun dispatch(request: RecordingSeekRequest) {
            check(!failDispatch) { "player rejected seek" }
            trace += "dispatch-seek"
        }

        override suspend fun setPlaying(playing: Boolean) {
            playingStates += playing
            snapshot = snapshot.copy(isPlaying = playing, playWhenReady = playing)
        }

        override suspend fun dispatch(
            request: RecordingSeekRequest,
            origin: RecordingPlayerSnapshot,
            requested: RecordingPlayerSnapshot,
        ): Long {
            val generation = snapshot.dispatchGeneration + 1L
            snapshot = snapshot.copy(dispatchGeneration = generation)
            dispatch(request)
            return generation
        }

        override suspend fun dispatch(
            request: RecordingSeekRequest,
            origin: RecordingPlayerSnapshot,
            requested: RecordingPlayerSnapshot,
            onGenerationReserved: (Long) -> Unit,
        ) {
            val generation = snapshot.dispatchGeneration + 1L
            onGenerationReserved(generation)
            snapshot = snapshot.copy(dispatchGeneration = generation)
            onDispatch?.invoke()
            dispatch(request)
        }

        override suspend fun stopAndClear() = Unit

        override suspend fun replacePlaylist(
            mediaItems: List<androidx.media3.common.MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
            speed: Float,
            startPlaying: Boolean,
        ) {
            if (failPlaylistReplacement) error("player rejected playlist replacement")
            trace += "replace-playlist"
            val item = mediaItems.getOrNull(startIndex)
            snapshot = snapshot.copy(
                catalogBookId = replacementCatalogBookIds.removeFirstOrNull()
                    ?: replacementCatalogBookId
                    ?: requireNotNull(item).let { requireNotNull(MediaItems.catalogBookId(it)) },
                partId = item?.let { MediaItems.partId(it) } ?: "part-1",
                mediaItemIndex = startIndex,
                offsetMs = startPositionMs,
                isPlaying = startPlaying,
                playWhenReady = startPlaying,
            )
        }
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
            trace += "persist-stop"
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
        fun completedEvent(id: String, recordBookId: String, offsetMs: Long) = HistoryEvent(
            id = id,
            sessionId = "session",
            sequence = 1L,
            atMs = 0L,
            kind = EventKind.SEEK,
            origin = app.storywire.model.records.SavedPosition(recordBookId, "part-1", offsetMs, offsetMs, "layout"),
            requested = null,
            actual = null,
            status = OperationStatus.COMPLETED,
            reason = "skip",
            relatedEventId = null,
        )

        fun navigationState(
            currentIndex: Int,
            currentPositionMs: Long,
            durationMs: Long = C.TIME_UNSET,
            previousIndex: Int = C.INDEX_UNSET,
            nextIndex: Int = C.INDEX_UNSET,
        ) = RecordingNavigationState(
            currentMediaItemIndex = currentIndex,
            currentPositionMs = currentPositionMs,
            currentDurationMs = durationMs,
            seekBackIncrementMs = 10_000L,
            seekForwardIncrementMs = 10_000L,
            previousMediaItemIndex = previousIndex,
            nextMediaItemIndex = nextIndex,
            maxSeekToPreviousPositionMs = 3_000L,
        )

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
