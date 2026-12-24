package app.storywire.playback

import app.storywire.model.records.EventKind
import app.storywire.model.records.HistoryEvent
import app.storywire.model.records.OperationStatus
import app.storywire.model.records.SavedPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoPolicyTest {
    @Test
    fun sleepRecoveryCanReturnToTheOriginalPausedPosition() {
        val policy = UndoPolicy()
        val jump = event("recovery", "book", 1234)
        policy.onSeek(jump, "sleep_recovery", 0, 8_000, wasPlaying = false)
        assertEquals(jump.origin, policy.target(1))
        assertEquals(false, policy.consume()?.wasPlaying)
    }

    @Test
    fun consecutiveSkipsKeepOriginAndExpireAtRefreshedDeadline() {
        val first = event("first", "book", 100)
        val second = event("second", "book", 200)
        val policy = UndoPolicy()

        policy.onSeek(first, "skip", 0, 8_000, wasPlaying = true)
        policy.onSeek(second, "skip", 1_000, 8_000, wasPlaying = false)

        assertEquals(first.origin, policy.target(8_999))
        val grouped = policy.consume()
        assertEquals(first.origin, grouped?.origin)
        assertEquals("first", grouped?.groupId)
        assertEquals("second", grouped?.eventId)
        assertEquals(true, grouped?.wasPlaying)

        val expiryPolicy = UndoPolicy()
        expiryPolicy.onSeek(first, "skip", 0, 8_000, wasPlaying = true)
        expiryPolicy.onSeek(second, "skip", 1_000, 8_000, wasPlaying = false)
        assertNull(expiryPolicy.target(9_000))
    }

    @Test
    fun differentCauseReplacesGroup() {
        val first = event("first", "book", 100)
        val second = event("second", "book", 200)
        val policy = UndoPolicy()

        policy.onSeek(first, "skip", 0, 8_000)
        policy.onSeek(second, "chapter", 1_000, 8_000)

        assertEquals(second.origin, policy.target(1_000))
        assertEquals("second", policy.consume()?.groupId)
    }

    @Test
    fun bookSwitchReplacesGroup() {
        val policy = UndoPolicy()
        policy.onSeek(event("first", "book-a", 100), "skip", 0, 8_000)
        policy.onSeek(event("second", "book-b", 200), "skip", 1_000, 8_000)

        assertEquals("book-b", policy.consume()?.bookId)
    }

    @Test
    fun consumeIsOnceAndInvalidateClears() {
        val policy = UndoPolicy()
        policy.onSeek(event("first", "book", 100), "skip", 0, 8_000)

        assertEquals("first", policy.consume()?.eventId)
        assertNull(policy.consume())
        policy.onSeek(event("second", "book", 200), "skip", 0, 8_000)
        policy.invalidate()
        assertNull(policy.target(0))
    }

    @Test
    fun ineligibleCausesAndNonSeekEventsAreIgnored() {
        val policy = UndoPolicy()
        policy.onSeek(event("one", "book", 100, EventKind.PAUSE), "skip", 0, 8_000)
        policy.onSeek(event("two", "book", 200), "tap", 0, 8_000)
        policy.onSeek(event("three", "book", 300), "external_controller", 0, 8_000)

        assertEquals("three", policy.consume()?.eventId)
    }

    @Test
    fun zeroOrNegativeTimeoutDoesNotCreateLiveTarget() {
        val policy = UndoPolicy()
        policy.onSeek(event("zero", "book", 100), "skip", 10, 0)
        assertNull(policy.target(10))
        policy.onSeek(event("negative", "book", 100), "skip", 10, -1)
        assertNull(policy.target(10))
    }

    @Test
    fun expiryUsesElapsedTimeOnly() {
        val policy = UndoPolicy()
        policy.onSeek(event("one", "book", 100), "skip", 1_000, 100)

        assertEquals(event("one", "book", 100).origin, policy.target(1_099))
        assertNull(policy.target(1_100))
    }

    private fun event(id: String, bookId: String, offset: Long, kind: EventKind = EventKind.SEEK) =
        HistoryEvent(
            id = id,
            sessionId = "session",
            sequence = 1,
            atMs = 0,
            kind = kind,
            origin = SavedPosition(bookId, "part", offset, offset, "layout"),
            requested = null,
            actual = null,
            status = OperationStatus.COMPLETED,
            reason = null,
            relatedEventId = null,
        )
}
