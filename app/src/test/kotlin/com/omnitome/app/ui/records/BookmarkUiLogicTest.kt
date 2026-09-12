package com.omnitome.app.ui.records

import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.SavedPosition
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
    fun feedbackSlotKeepsReservedHeightRegardlessOfMessage() {
        assertEquals(bookmarkFeedbackSlotHeightDp(false), bookmarkFeedbackSlotHeightDp(true))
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

    private fun bookmark(id: String) = Bookmark(
        id = id,
        position = SavedPosition("record-book", "part-1", 3_000L, 3_000L, "layout"),
        title = "Original",
        note = "Old note",
        createdAtMs = 1L,
        updatedAtMs = 1L,
    )
}
