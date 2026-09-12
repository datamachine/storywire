package com.omnitome.app.ui.records

import com.omnitome.model.records.EventKind
import com.omnitome.model.records.HistoryEvent
import com.omnitome.model.records.OperationStatus
import com.omnitome.model.records.SavedPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryUiLogicTest {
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

    private fun event(id: String, sequence: Long, kind: EventKind): HistoryEvent =
        HistoryEvent(id, "session", sequence, sequence * 1_000L, kind, position(sequence * 1_000L), null, null, OperationStatus.COMPLETED, null, null)

    private fun position(offset: Long): SavedPosition = SavedPosition("book", "part", offset, offset, "layout")
}
