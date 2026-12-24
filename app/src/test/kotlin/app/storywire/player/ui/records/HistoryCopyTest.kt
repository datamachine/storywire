package app.storywire.player.ui.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.HistorySession
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.SavedPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryCopyTest {
    @Test
    fun sessionLabelsShowInterruptedAndPositionChangesOnlyTogether() {
        assertEquals(
            "Listening session",
            historySessionLabel(session(interrupted = false, navigationOnly = false)),
        )
        assertEquals(
            "Position changes only",
            historySessionLabel(session(interrupted = false, navigationOnly = true)),
        )
        assertEquals(
            "Interrupted",
            historySessionLabel(session(interrupted = true, navigationOnly = false)),
        )
        assertEquals(
            "Interrupted · Position changes only",
            historySessionLabel(session(interrupted = true, navigationOnly = true)),
        )
    }

    @Test
    fun eventPhrasesDescribeRecordedActionsInPlainLanguage() {
        assertEquals("Started listening", historyEventPhrase(event(EventKind.START)))
        assertEquals("Paused", historyEventPhrase(event(EventKind.PAUSE)))
        assertEquals("Auto-saved", historyEventPhrase(event(EventKind.CHECKPOINT)))
        assertEquals("Changed part", historyEventPhrase(event(EventKind.SEEK, reason = "part")))
        assertEquals("Moved to a new position", historyEventPhrase(event(EventKind.SEEK, reason = "scrub")))
        assertEquals("Rewound after a break", historyEventPhrase(event(EventKind.RECOVERY, reason = "context_rewind")))
        assertEquals("Undid a position change", historyEventPhrase(event(EventKind.RECOVERY, reason = "undo")))
        assertEquals("Returned to a saved position", historyEventPhrase(event(EventKind.RECOVERY, reason = "restore")))
    }

    @Test
    fun reasonsHideUserAndRedundantValuesButKeepUsefulContext() {
        assertNull(historyEventReasonLabel(null))
        assertNull(historyEventReasonLabel("user"))
        assertNull(historyEventReasonLabel("part"))
        assertNull(historyEventReasonLabel("context_rewind"))
        assertNull(historyEventReasonLabel("undo"))
        assertNull(historyEventReasonLabel("restore"))
        assertEquals("Used the progress bar", historyEventReasonLabel("scrub"))
        assertEquals("Opened a bookmark", historyEventReasonLabel("bookmark"))
        assertEquals("Returned from a sleep timer", historyEventReasonLabel("sleep_recovery"))
        assertEquals("Changed with an external control", historyEventReasonLabel("external_seek"))
        assertEquals("Some custom reason", historyEventReasonLabel("some_custom_reason"))
    }

    @Test
    fun nonCompletedOperationsKeepTheirStatus() {
        assertNull(historyEventStatusLabel(OperationStatus.COMPLETED))
        assertEquals("Outcome not recorded", historyEventStatusLabel(OperationStatus.PENDING))
        assertEquals("Failed", historyEventStatusLabel(OperationStatus.FAILED))
        assertEquals("Interrupted", historyEventStatusLabel(OperationStatus.INTERRUPTED))
    }

    @Test
    fun clearDialogNamesTheBookAndExplainsInsightsAndPlayback() {
        assertEquals("Clear history for East of Eden?", historyClearTitle("East of Eden"))
        assertEquals("Clear history?", historyClearTitle("A very long audiobook title that will not fit in the title"))

        val normal = historyClearParagraphs("East of Eden", bookIsPlaying = false)
        assertEquals(
            "This deletes all listening sessions, saved positions, and position changes for this book. It can't be undone.",
            normal[0],
        )
        assertEquals(
            "Listening insights will no longer include this book's sessions. Bookmarks and your current listening position stay.",
            normal[1],
        )
        assertEquals(2, normal.size)

        val playing = historyClearParagraphs("East of Eden", bookIsPlaying = true)
        assertEquals("If this book is playing, a new session starts from your current position.", playing.last())

        val longTitle = historyClearParagraphs(
            "A very long audiobook title that will not fit in the title",
            bookIsPlaying = false,
        )
        assertEquals("Clear history?", historyClearTitle("A very long audiobook title that will not fit in the title"))
        assertEquals(
            "This deletes all listening sessions, saved positions, and position changes for " +
                "A very long audiobook title that will not fit in the title. It can't be undone.",
            longTitle[0],
        )
    }

    @Test
    fun previewRemainingLabelRoundsUpAndUsesSingularAtOneSecond() {
        assertEquals("12 seconds left", historyPreviewRemainingLabel(12_000L))
        assertEquals("8 seconds left", historyPreviewRemainingLabel(7_600L))
        assertEquals("1 second left", historyPreviewRemainingLabel(1L))
        assertEquals("0 seconds left", historyPreviewRemainingLabel(-50L))
    }

    @Test
    fun bannerBodiesDescribeRetainedAndUnavailableStates() {
        assertEquals(
            "You can review this history, but saved positions can't be previewed or opened until the book is relinked.",
            historyRetainedBannerBody(),
        )
        assertEquals(
            "History is still available to review. Reconnect this book's source to preview or open a saved position.",
            historyUnavailableBannerBody(),
        )
    }

    private fun session(interrupted: Boolean, navigationOnly: Boolean) =
        HistorySession("session", "book", 0L, 1L, interrupted, navigationOnly)

    private fun event(kind: EventKind, reason: String? = null): HistoryEvent =
        HistoryEvent(
            id = "event",
            sessionId = "session",
            sequence = 1L,
            atMs = 1_000L,
            kind = kind,
            origin = SavedPosition("book", "part", 0L, 0L, "layout"),
            requested = null,
            actual = null,
            status = OperationStatus.COMPLETED,
            reason = reason,
            relatedEventId = null,
        )
}
