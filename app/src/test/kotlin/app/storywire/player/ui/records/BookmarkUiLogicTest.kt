package app.storywire.player.ui.records

import app.storywire.model.Book
import app.storywire.model.BookPart
import app.storywire.model.PlaybackResource
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import app.storywire.model.records.Bookmark
import app.storywire.model.records.LayoutPart
import app.storywire.model.records.MediaLayout
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkUiLogicTest {
    @Test
    fun pendingBookmarkDisablesActionButDurableSuccessEnablesAnotherCapture() {
        assertFalse(bookmarkActionEnabled(BookmarksUiState(isSaving = true)))
        assertTrue(bookmarkActionEnabled(BookmarksUiState(bookmarkSaved = true)))
    }

    @Test
    fun untitledBookmarkGetsAReadableCoordinateFallback() {
        val bookmark = bookmark("fallback").copy(title = " ", position = bookmark("fallback").position.copy(offsetMs = 23_000L))

        assertEquals("Bookmark at 0:23", bookmarkDisplayTitle(bookmark))
        assertEquals("Named bookmark", bookmarkDisplayTitle(bookmark.copy(title = " Named bookmark ")))
    }

    @Test
    fun bookmarkActionDoesNotPromisePlaybackWhenUnavailable() {
        assertEquals("Go to position", bookmarkPositionActionLabel(playbackEnabled = true))
        assertEquals("Unavailable", bookmarkPositionActionLabel(playbackEnabled = false))
    }

    @Test
    fun bookmarkPositionLabelUsesPartOrdinalInsteadOfOpaqueRecordId() {
        val bookmark = bookmark("position").copy(
            position = SavedPosition("record-book", "part-2", 1_200L, null, "layout"),
        )
        val record = RecordBook(
            "record-book",
            "catalog-book",
            "Test book",
            null,
            MediaLayout.fromParts(listOf(LayoutPart("part-1", 5_000L), LayoutPart("part-2", 8_000L))),
        )

        assertEquals("Track 2 of 2 · 0:01", bookmarkPositionLabel(bookmark, null, record))
        assertEquals("0:01 · Track 2 of 2", bookmarkPositionLabel(bookmark, null, record, timeFirst = true))
    }

    @Test
    fun feedbackSlotDoesNotReserveSpaceWhenHidden() {
        assertEquals(0, bookmarkFeedbackSlotHeightDp(false))
        assertEquals(64, bookmarkFeedbackSlotHeightDp(true))
    }

    @Test
    fun incidentalRowActionDoesNothingWhileExplicitActionsUseStableBookmarkId() {
        val bookmark = bookmark("stable-bookmark")
        val calls = mutableListOf<String>()

        dispatchBookmarkRowAction(BookmarkRowAction.IncidentalContact, bookmark, calls::add, calls::add, calls::add)
        assertTrue(calls.isEmpty())

        dispatchBookmarkRowAction(BookmarkRowAction.Jump, bookmark, calls::add, calls::add, calls::add)
        dispatchBookmarkRowAction(BookmarkRowAction.Edit, bookmark, calls::add, calls::add, calls::add)
        dispatchBookmarkRowAction(BookmarkRowAction.Delete, bookmark, calls::add, calls::add, calls::add)
        assertEquals(listOf("stable-bookmark", "stable-bookmark", "stable-bookmark"), calls)
    }

    @Test
    fun editorFieldsOnlyChangeTitleAndNote() {
        val original = bookmark("stable-bookmark")
        val edited = editedBookmark(original, " Updated ", " Note ")

        assertEquals(original.id, edited.id)
        assertEquals(original.position, edited.position)
        assertEquals("Updated", edited.title)
        assertEquals("Note", edited.note)
    }

    @Test
    fun crossBookJumpUsesSavedOffsetWhenWholeBookCoordinateIsMissing() = runTest {
        val book = testBook()
        val record = RecordBook(
            id = "record-book",
            catalogBookId = book.id,
            title = book.title,
            author = null,
            layout = MediaLayout.fromParts(listOf(LayoutPart("part-1", 5_000L), LayoutPart("part-2", 8_000L))),
        )
        val bookmark = bookmark("stable-bookmark").copy(
            position = SavedPosition("record-book", "part-2", 1_200L, null, record.layout.revision),
        )
        var playedPosition = -1L
        val actions = FakeBookmarkPlaybackActions(currentBookId = "other-book", onPlay = { playedPosition = it })

        assertTrue(jumpToBookmarkForUi(book, record, bookmark, actions).isSuccess)
        assertEquals(6_200L, playedPosition)
    }

    @Test
    fun currentBookJumpRestoresExactSavedPosition() = runTest {
        val book = testBook()
        val record = RecordBook("record-book", book.id, book.title, null, MediaLayout.fromParts(listOf(LayoutPart("part-1", 5_000L), LayoutPart("part-2", 8_000L))))
        val bookmark = bookmark("stable-bookmark").copy(position = SavedPosition("record-book", "part-2", 1_200L, null, record.layout.revision))
        var restored: SavedPosition? = null
        val actions = FakeBookmarkPlaybackActions(currentBookId = book.id, onRestore = { restored = it })

        assertTrue(jumpToBookmarkForUi(book, record, bookmark, actions).isSuccess)
        assertEquals(bookmark.position, restored)
    }

    @Test
    fun crossBookJumpRecomputesPopulatedWholePositionFromCurrentDurations() = runTest {
        val book = testBook().copy(
            parts = testBook().parts.map { part ->
                if (part.id == "part-1") part.copy(durationMs = 6_000L) else part
            },
        )
        val record = RecordBook(
            "record-book",
            book.id,
            book.title,
            null,
            MediaLayout.fromParts(listOf(LayoutPart("part-1", 5_000L), LayoutPart("part-2", 8_000L))),
        )
        val bookmark = bookmark("stable-bookmark").copy(
            // Captured against the old 5-second first part: 5,000 + 1,200.
            position = SavedPosition("record-book", "part-2", 1_200L, 6_200L, record.layout.revision),
        )
        var playedPosition = -1L
        val actions = FakeBookmarkPlaybackActions(currentBookId = "other-book", onPlay = { playedPosition = it })

        assertTrue(jumpToBookmarkForUi(book, record, bookmark, actions).isSuccess)
        assertEquals(7_200L, playedPosition)
    }

    @Test
    fun linkedRecordAttachmentErrorStillAllowsSafePlayback() {
        val book = testBook()
        val record = RecordBook("record-book", book.id, book.title, null, MediaLayout.fromParts(listOf(LayoutPart("part-1", 5_000L), LayoutPart("part-2", 8_000L))))

        assertTrue(bookmarkPlaybackEnabled(book, record, attachmentError = true))
        assertFalse(bookmarkPlaybackEnabled(null, record, attachmentError = true))
    }

    private fun testBook() = Book(
        id = "catalog-book",
        title = "Test book",
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        cover = null,
        totalDurationMs = 13_000L,
        parts = listOf(
            BookPart("part-1", "Part 1", 0, 5_000L, FakePlaybackResource),
            BookPart("part-2", "Part 2", 1, 8_000L, FakePlaybackResource),
        ),
        chapters = emptyList(),
        progress = null,
        addedAtMs = 0L,
        lastPlayedAtMs = null,
    )

    private val FakePlaybackResource = PlaybackResource.Source(
        SourcePartRef(
            SourceBookRef(SourceAccount("test", "user"), "library", "book"),
            "audio",
        ),
    )

    private class FakeBookmarkPlaybackActions(
        override val currentBookId: String?,
        private val onRestore: (SavedPosition) -> Unit = {},
        private val onPlay: (Long) -> Unit = {},
    ) : BookmarkPlaybackActions {
        override suspend fun restore(position: SavedPosition): Result<Unit> {
            onRestore(position)
            return Result.success(Unit)
        }

        override suspend fun play(book: Book, wholeBookPositionMs: Long): Result<Unit> {
            onPlay(wholeBookPositionMs)
            return Result.success(Unit)
        }
    }

    private fun bookmark(id: String) = Bookmark(
        id = id,
        position = SavedPosition("record-book", "part-1", 3_000L, 3_000L, "layout"),
        title = "Original",
        note = "Old note",
        createdAtMs = 1L,
        updatedAtMs = 1L,
    )
}
