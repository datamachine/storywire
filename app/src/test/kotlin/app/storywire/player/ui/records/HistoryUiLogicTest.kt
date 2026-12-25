package app.storywire.player.ui.records

import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.Chapter
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.SavedPosition
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryUiLogicTest {
    private fun placesFor(vararg events: HistoryEvent, jump: HistoryEvent? = null): List<HistorySavedPosition> {
        val session = HistorySession("session", "book", 0, null, interrupted = true, navigationOnly = false)
        return historySavedPositions(
            HistoryUiState(
                sessions = listOf(HistorySessionRow(session)),
                summaryEvents = mapOf(session.id to events.toList()),
                recentJumps = listOfNotNull(jump),
            ),
        )
    }

    @Test
    fun newestPauseComesFirstEvenWhenAJumpWentBackwards() {
        val start = event("start", 1, EventKind.START)
        val jump = event("jump", 2, EventKind.SEEK).copy(origin = position(122_000), actual = position(0))
        val pause = event("pause", 3, EventKind.PAUSE).copy(actual = position(98_913))
        val places = placesFor(pause, start, jump = jump)
        assertTrue(jump.isUndoableJump())
        assertEquals(listOf(position(98_913), position(1_000)), places.map { it.position })
    }

    @Test
    fun placesDoNotDuplicateOneDisplayedSecondOrUseUnconfirmedDestinations() {
        val start = event("start", 1, EventKind.START)
        val pending = event("jump", 2, EventKind.SEEK).copy(
            origin = position(1_230),
            requested = position(30_000),
            status = OperationStatus.PENDING,
        )
        assertTrue(!pending.isUndoableJump())
        assertTrue(!start.copy(kind = EventKind.SEEK, actual = position(1_230)).isUndoableJump())
        assertTrue(!start.copy(kind = EventKind.SEEK, actual = position(9_000), reason = "context_rewind").isUndoableJump())
        assertEquals(position(1_230), placesFor(start, pending, jump = pending).single().position)
        val pause = event("pause", 3, EventKind.PAUSE).copy(actual = position(1_000).copy(partId = "second"))
        assertEquals(2, placesFor(start, pause).size)
    }

    @Test
    fun beforeNavigationUsesOriginEvenWhenJumpCompleted() {
        for (kind in listOf(EventKind.SEEK, EventKind.RECOVERY)) {
            val jump = event("jump", 3L, kind).copy(actual = position(25_000L), status = OperationStatus.COMPLETED)
            assertEquals(position(3_000L), positionBeforeNavigation(jump))
        }
        assertEquals(null, positionBeforeNavigation(event("pause", 2L, EventKind.PAUSE)))
    }

    @Test
    fun sessionSummarySharesLocationOnlyWithinTheSamePart() {
        assertEquals("Chapter 1 · 0:05 → 1:38", historySessionPositionSummary("Chapter 1 · 0:05", "Chapter 1 · 1:38"))
        assertEquals("No saved position", historySessionPositionSummary(null, null))
    }

    @Test
    fun savedPositionsIncludeSessionStartAndOmitTheQuickCardOrigin() {
        val session = HistorySession("session", "book", 0, null, interrupted = false, navigationOnly = false)
        val start = event("start", 1, EventKind.START).copy(origin = position(0), actual = position(0))
        val seek = event("seek", 2, EventKind.SEEK).copy(
            origin = position(2_000),
            actual = position(5_000),
        )
        val pause = event("pause", 3, EventKind.PAUSE).copy(origin = position(8_000), actual = position(8_000))
        val state = HistoryUiState(
            sessions = listOf(HistorySessionRow(session)),
            summaryEvents = mapOf(session.id to listOf(start, seek, pause)),
            recentJumps = listOf(seek),
        )

        val quick = historyQuickPosition(state)
        val places = historySavedPositions(state)

        assertEquals(position(2_000), quick?.origin)
        assertEquals(position(5_000), quick?.destination)
        assertEquals(listOf(position(8_000), position(0)), places.map { it.position })
        assertEquals(listOf("Paused", "Start of session"), places.map { it.phrase })
        assertTrue(places.first().isLatestForSession)
        assertTrue(places.last().isSessionStart)
    }

    @Test
    fun savedPositionsKeepEarlierNavigationOriginsAndInterruptedContext() {
        val session = HistorySession("session", "book", 0, null, interrupted = true, navigationOnly = false)
        val start = event("start", 1, EventKind.START).copy(origin = position(0), actual = position(0))
        val seek = event("seek", 2, EventKind.SEEK).copy(origin = position(2_000), actual = position(5_000))
        val pause = event("pause", 3, EventKind.PAUSE).copy(origin = position(8_000), actual = position(8_000))
        val newerJump = event("jump-2", 4, EventKind.SEEK).copy(origin = position(10_000), actual = position(11_000))
        val state = HistoryUiState(
            sessions = listOf(HistorySessionRow(session)),
            summaryEvents = mapOf(session.id to listOf(start, seek, pause, newerJump)),
            recentJumps = listOf(newerJump, seek),
        )

        val places = historySavedPositions(state)

        assertEquals(listOf(position(11_000), position(2_000), position(0)), places.map { it.position })
        assertEquals(
            listOf("Moved here", "Before the move", "Start of session"),
            places.map { it.phrase },
        )
        assertTrue(places.first().isLatestForSession)
        assertTrue(places.first().session.interrupted)
        assertTrue(places[1].isNavigationOrigin)
    }

    @Test
    fun savedPositionsKeepPendingNavigationOriginAsAnAttempt() {
        val session = HistorySession("session", "book", 0, null, interrupted = false, navigationOnly = false)
        val pending = event("pending", 1, EventKind.SEEK).copy(
            origin = position(1_230),
            requested = position(30_000),
            status = OperationStatus.PENDING,
        )
        val state = HistoryUiState(
            sessions = listOf(HistorySessionRow(session)),
            summaryEvents = mapOf(session.id to listOf(pending)),
            recentJumps = listOf(pending),
        )

        val places = historySavedPositions(state)

        assertEquals(listOf(position(1_230)), places.map { it.position })
        assertEquals(listOf("Before an attempt"), places.map { it.phrase })
        assertEquals(null, historyQuickPosition(state))
    }

    @Test
    fun quickPositionSelectsNewestUndoableJumpEvenWhenANonUndoableEventComesFirst() {
        val pending = event("pending", 3, EventKind.SEEK).copy(status = OperationStatus.PENDING)
        val rewind = event("rewind", 2, EventKind.RECOVERY).copy(
            reason = "context_rewind",
            actual = position(2_000),
        )
        val seek = event("seek", 1, EventKind.SEEK).copy(origin = position(9_000), actual = position(4_000))
        val state = HistoryUiState(recentJumps = listOf(pending, rewind, seek))

        assertEquals("seek", historyQuickPosition(state)?.event?.id)
    }

    @Test
    fun positionUnavailableReasonsDistinguishRetainedUnavailableAndUnresolved() {
        val layout = MediaLayout.fromParts(listOf(LayoutPart("part", 20_000L)))
        val valid = SavedPosition("book", "part", 1_000L, null, layout.revision)
        val staleLayout = valid.copy(layoutRevision = "other-layout")

        assertEquals(null, historyPositionUnavailableReason(valid, layout, isRetained = false, isUnavailable = false))
        assertTrue(
            historyPositionUnavailableReason(valid, layout, isRetained = true, isUnavailable = false)!!
                .contains("removed from your library"),
        )
        assertTrue(
            historyPositionUnavailableReason(valid, layout, isRetained = false, isUnavailable = true)!!
                .contains("Audio for this book isn't available"),
        )
        assertTrue(
            historyPositionUnavailableReason(staleLayout, layout, isRetained = false, isUnavailable = false)!!
                .contains("current audio layout"),
        )
        assertEquals("Relink this book to go back.", historyQuickUnavailableReason(valid, layout, true, false))
        assertEquals("Audio is unavailable.", historyQuickUnavailableReason(valid, layout, false, true))
    }

    @Test
    fun completedSeekUsesActualAndPendingSeekUsesOrigin() {
        val seek = event("seek", 3L, EventKind.SEEK).copy(
            requested = position(20_000L),
            actual = position(25_000L),
            status = OperationStatus.COMPLETED,
        )
        val pending = seek.copy(id = "pending", actual = null, status = OperationStatus.PENDING)

        assertEquals(HistoryPositionEndpoint.DESTINATION, historyCandidate(seek)?.endpoint)
        assertEquals(position(25_000L), historyCandidate(seek)?.position)
        assertEquals(HistoryPositionEndpoint.ORIGIN, historyCandidate(pending)?.endpoint)
        assertEquals(position(3_000L), historyCandidate(pending)?.position)
    }

    @Test
    fun requestedDestinationIsNeverCandidate() {
        val event = event("seek", 1L, EventKind.SEEK).copy(
            requested = position(50_000L),
            actual = null,
            status = OperationStatus.FAILED,
        )
        assertEquals(position(1_000L), historyCandidate(event)?.position)
        assertTrue(historyCandidate(event)?.label?.contains("Before") == true)
    }

    @Test
    fun exactPauseResumeActivityGroupsAndKeepsSeekVisible() {
        val pause = event("pause", 4L, EventKind.PAUSE).copy(actual = position(3_000L))
        val resume = event("resume", 3L, EventKind.RESUME).copy(actual = position(3_000L))
        val seek = event("seek", 2L, EventKind.SEEK).copy(actual = position(9_000L))
        val items = groupHistoryEvents(listOf(pause, resume, seek), hasOlderPage = false)

        assertEquals(2, items.size)
        assertTrue(items[0] is HistoryPauseResumeGroup)
        assertEquals(2, (items[0] as HistoryPauseResumeGroup).events.size)
        assertTrue(items[1] is HistoryEventItem)
    }

    @Test
    fun checkpointRangeRetainsEveryPointAndMarksPartialTail() {
        val newest = event("checkpoint-2", 2L, EventKind.CHECKPOINT).copy(atMs = 20_000L, actual = position(2_000L))
        val older = event("checkpoint-1", 1L, EventKind.CHECKPOINT).copy(atMs = 10_000L, actual = position(1_000L))
        val items = groupHistoryEvents(listOf(newest, older), hasOlderPage = true)

        assertEquals(1, items.size)
        val group = items.single() as HistoryCheckpointGroup
        assertEquals(listOf("checkpoint-2", "checkpoint-1"), group.events.map { it.id })
        assertTrue(group.mayContinue)
    }

    @Test
    fun positionLabelUsesCatalogPartNameWithoutExposingPartId() {
        val book = testBook(
            parts = listOf(BookPart("opaque-part-id", "Opening", 0, 20_000L, fakePlaybackResource)),
        )
        val saved = SavedPosition("record", "opaque-part-id", 42_000L, 42_000L, "layout")

        assertEquals("Chapter 1 · Opening · 0:42", historyPositionLabel(saved, book, layoutFor(book)))
    }

    @Test
    fun positionLabelUsesChapterNameWhenChapterContextIsAvailable() {
        val book = testBook(
            parts = listOf(BookPart("opaque-part-id", "Audio file", 0, 20_000L, fakePlaybackResource)),
            chapters = listOf(Chapter("chapter-1", "The opening", 0L, 20_000L)),
        )
        val saved = SavedPosition("record", "opaque-part-id", 42_000L, 10_000L, "layout")

        assertEquals("Chapter 1 · The opening · 0:42", historyPositionLabel(saved, book, layoutFor(book)))
    }

    @Test
    fun positionLabelSuppressesAudioFilenameAndKeepsPartOrdinal() {
        val book = testBook(
            parts = listOf(BookPart("opaque-part-id", "03.mp3", 0, 20_000L, fakePlaybackResource)),
        )
        val saved = SavedPosition("record", "opaque-part-id", 42_000L, 42_000L, "layout")

        assertEquals("Chapter 1 · 0:42", historyPositionLabel(saved, book, layoutFor(book)))
    }

    @Test
    fun retainedPositionFallsBackToPartOrdinalWithoutExposingPartId() {
        val saved = SavedPosition("record", "opaque-part-id", 42_000L, null, "layout")
        val layout = MediaLayout.fromParts(listOf(LayoutPart("other-part", 20_000L), LayoutPart("opaque-part-id", 20_000L)))

        assertEquals("Chapter 2 · 1:02", historyPositionLabel(saved, null, layout))
    }

    @Test
    fun unknownPositionUsesGenericLabelWithoutExposingPartId() {
        val saved = SavedPosition("record", "very-long-part-guid", 42_000L, null, "layout")

        assertEquals("Saved position · 0:42", historyPositionLabel(saved, null, MediaLayout.fromParts(emptyList())))
    }

    @Test
    fun sessionPositionSummaryCollapsesIdenticalEndpoints() {
        assertEquals("Chapter 1 · 0:42", historySessionPositionSummary("Chapter 1 · 0:42", "Chapter 1 · 0:42"))
        assertEquals("Chapter 1 · 0:42 → Chapter 2 · 1:03", historySessionPositionSummary("Chapter 1 · 0:42", "Chapter 2 · 1:03"))
    }

    @Test
    fun immediateRestoreOpensPlayerOnlyAfterRestoreSucceeds() = runTest {
        val saved = position(42_000L)
        var restored: SavedPosition? = null
        var openedPlayer = false

        val result = restoreHistoryPositionImmediately(
            saved,
            restoreEnabled = true,
            restore = { restored = it; Result.success(Unit) },
            onRestored = { openedPlayer = true },
        )

        assertTrue(result.isSuccess)
        assertEquals(saved, restored)
        assertTrue(openedPlayer)
    }

    @Test
    fun immediateRestoreDoesNotInvokeUnavailableAction() = runTest {
        var restoreCalls = 0
        var openedPlayer = false

        val result = restoreHistoryPositionImmediately(
            position(42_000L),
            restoreEnabled = false,
            restore = { restoreCalls += 1; Result.success(Unit) },
            onRestored = { openedPlayer = true },
        )

        assertTrue(result.isFailure)
        assertEquals(0, restoreCalls)
        assertTrue(!openedPlayer)
    }

    @Test
    fun openingDetailPagesDoesNotChangeSavedPositions() {
        val session = HistorySession("session", "book", 0, null, false, false)
        val row = HistorySessionRow(session)
        val state = HistoryUiState(
            sessions = listOf(row),
            summaryEvents = mapOf(session.id to listOf(event("start", 1, EventKind.START), event("stop", 5, EventKind.STOP))),
        )
        val loaded = row.copy(events = listOf(event("extra", 3, EventKind.SEEK)))
        assertEquals(historySavedPositions(state), historySavedPositions(state.copy(sessions = listOf(loaded))))
    }

    @Test
    fun multipartTimeUsesBookClockOrNamesThePartWhenLengthsAreUnknown() {
        val layout = MediaLayout.fromParts(listOf(LayoutPart("first", null), LayoutPart("part", 90_000L)))
        val point = position(42_000L)
        assertEquals("2:00:42", historyPositionTime(point.copy(wholeBookMs = 7_242_000L), layout))
        assertEquals("0:42 into chapter 2", historyPositionTime(point.copy(wholeBookMs = null), layout))
    }

    @Test
    fun sessionDurationExcludesPausedTimeAndNavigation() {
        val events = listOf(
            event("start", 1, EventKind.START),
            event("pause", 4, EventKind.PAUSE),
            event("move", 8, EventKind.SEEK),
            event("resume", 10, EventKind.RESUME),
            event("checkpoint", 15, EventKind.CHECKPOINT),
        )
        assertEquals(8_000L, historyListeningMs(events))
        assertEquals(0L, historyListeningMs(listOf(events[2])))
    }

    @Test
    fun dayHeadingsKeepSessionOrderWhenTheClockChanges() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 24, 12, 0) }
        val item = placesFor(event("start", 1, EventKind.START)).single()
        val positions = listOf(0, 1, 0, 3).map { daysAgo ->
            val day = (now.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -daysAgo) }
            item.copy(atMs = day.timeInMillis)
        }
        val groups = historyDayGroups(positions, now)
        assertEquals(listOf("Today", "Yesterday", "Today", "Earlier"), groups.map { it.first })
        assertEquals(positions, groups.flatMap { it.second })
    }

    @Test
    fun serverMovesUseOneDescriptiveLabel() {
        val sync = event("sync", 1, EventKind.SEEK).copy(reason = "server_sync")
        assertEquals("Updated from Audiobookshelf", historyEventPhrase(sync))
        assertEquals(null, historyEventReasonLabel(sync.reason))
    }

    private fun event(id: String, sequence: Long, kind: EventKind): HistoryEvent =
        HistoryEvent(id, "session", sequence, sequence * 1_000L, kind, position(sequence * 1_000L), null, null, OperationStatus.COMPLETED, null, null)

    private fun position(offset: Long): SavedPosition = SavedPosition("book", "part", offset, offset, "layout")

    private fun layoutFor(book: Book): MediaLayout =
        MediaLayout.fromParts(book.parts.map { LayoutPart(it.id, it.durationMs) })

    private fun testBook(
        parts: List<BookPart>,
        chapters: List<Chapter> = emptyList(),
    ) = Book(
        id = "catalog-book",
        title = "Test book",
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = parts.sumOf { it.durationMs },
        parts = parts,
        chapters = chapters,
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )

    private val fakePlaybackResource = PlaybackResource.Source(
        SourcePartRef(
            SourceBookRef(SourceAccount("test", "user"), "library", "book"),
            "audio",
        ),
    )
}
