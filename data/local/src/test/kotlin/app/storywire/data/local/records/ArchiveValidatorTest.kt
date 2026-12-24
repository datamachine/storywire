package app.storywire.data.local.records

import app.storywire.model.records.EventKind
import app.storywire.model.records.OperationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveValidatorTest {
    @Test
    fun limitsAndVersionSupportAreExplicit() {
        assertEquals(100L * 1024 * 1024, ArchiveValidator.MAX_BYTES)
        assertEquals(1_000_000L, ArchiveValidator.MAX_RECORDS)
        assertTrue(ArchiveValidator.supportsVersion(1))
        assertFalse(ArchiveValidator.supportsVersion(2))
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveValidator.validate(ArchiveDocument(version = 2))
        }
    }

    @Test
    fun multipartPendingAndInterruptedRecordsValidate() {
        ArchiveValidator.validate(fixture())
    }

    @Test
    fun duplicateIdentitiesAndSessionSequencesAreRejected() {
        val duplicateBook = fixture().copy(books = listOf(book, book))
        assertThrows(IllegalArgumentException::class.java) { ArchiveValidator.validate(duplicateBook) }

        val duplicateSequence = fixture().copy(
            events = listOf(event, event.copy(id = "event-2")),
        )
        assertThrows(IllegalArgumentException::class.java) { ArchiveValidator.validate(duplicateSequence) }
    }

    @Test
    fun missingReferencesAndNegativeCoordinatesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveValidator.validate(fixture().copy(bookmarks = listOf(bookmark.copy(position = position.copy(partId = "missing")))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveValidator.validate(fixture().copy(bookmarks = listOf(bookmark.copy(position = position.copy(offsetMs = -1L)))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveValidator.validate(fixture().copy(events = listOf(event.copy(sessionId = "missing-session"))))
        }
    }

    @Test
    fun negativeSessionEndTimeIsRejected() {
        val invalid = fixture().copy(
            sessions = listOf(fixture().sessions.single().copy(endedAtMs = -1L)),
        )
        assertThrows(IllegalArgumentException::class.java) { ArchiveValidator.validate(invalid) }
    }

    private val position = ArchivePosition("book-1", "part-2", 5_000L, 65_000L, "layout-1")
    private val book = ArchiveBook("book-1", null, "Multipart", "Author", "layout-1")
    private val bookmark = ArchiveBookmark("bookmark-1", position, "A place", "content://note-looking-text", 10L, 11L)
    private val event = ArchiveEvent(
        id = "event-1",
        sessionId = "session-1",
        sequence = 0L,
        atMs = 10L,
        kind = EventKind.SEEK,
        origin = position.copy(offsetMs = 1_000L, wholeBookMs = 61_000L),
        requested = position,
        actual = position.copy(offsetMs = 5_500L, wholeBookMs = 65_500L),
        status = OperationStatus.PENDING,
        reason = "interrupted",
        relatedEventId = null,
    )

    private fun fixture() = ArchiveDocument(
        books = listOf(book),
        layouts = listOf(
            ArchiveLayout("book-1", "layout-1", listOf(ArchivePart("part-1", 60_000L), ArchivePart("part-2", null))),
        ),
        bookmarks = listOf(bookmark),
        sessions = listOf(ArchiveSession("session-1", "book-1", 1L, null, interrupted = true, navigationOnly = false, sessionOrdinal = 1L)),
        events = listOf(event),
    )
}
