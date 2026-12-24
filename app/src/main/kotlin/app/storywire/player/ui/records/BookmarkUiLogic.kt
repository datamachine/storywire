package app.storywire.player.ui.records

import app.storywire.model.records.Bookmark
import app.storywire.model.Book
import app.storywire.model.records.PositionResolution
import app.storywire.model.records.PositionResolver
import app.storywire.model.records.RecordBook
import app.storywire.model.records.SavedPosition
import app.storywire.player.ui.formatTime

/** Pure interaction rules shared by bookmark Compose surfaces and their unit tests. */
internal fun bookmarkActionEnabled(state: BookmarksUiState): Boolean = !state.isSaving

/** A missing title is still useful when it identifies the saved coordinate. */
internal fun bookmarkDisplayTitle(bookmark: Bookmark): String =
    bookmark.title?.trim()?.takeIf { it.isNotEmpty() }
        ?: "Bookmark at ${formatTime(bookmark.position.offsetMs)}"

/** This action moves to the saved coordinate; it does not promise to start playback. */
internal fun bookmarkPositionActionLabel(playbackEnabled: Boolean): String =
    if (playbackEnabled) "Go to position" else "Unavailable"

/** Formats the saved coordinate without exposing opaque part IDs from the record store. */
internal fun bookmarkPositionLabel(
    bookmark: Bookmark,
    catalogBook: Book?,
    recordBook: RecordBook?,
): String {
    val partIndex = catalogBook?.parts?.indexOfFirst { it.id == bookmark.position.partId }
        ?.takeIf { it >= 0 }
        ?: recordBook?.layout?.parts?.indexOfFirst { it.id == bookmark.position.partId }
            ?.takeIf { it >= 0 }
    val title = partIndex?.let { index ->
        catalogBook?.parts?.getOrNull(index)?.title?.trim()?.takeIf { it.isNotEmpty() }
            ?.takeUnless { AUDIO_FILE_NAME_PATTERN.matches(it) || it.equals(catalogBook.title, ignoreCase = true) }
    }
    val location = partIndex?.let { index ->
        "Part ${index + 1}${title?.let { " · $it" }.orEmpty()}"
    } ?: "Saved position"
    return "$location · ${formatTime(bookmark.position.offsetMs)}"
}

private val AUDIO_FILE_NAME_PATTERN = Regex("(?i)^.+\\.(aac|flac|m4a|m4b|mp3|ogg|wav)$")

/** Hidden bookmark feedback collapses so the player does not show an empty panel. */
internal fun bookmarkFeedbackSlotHeightDp(hasMessage: Boolean): Int = if (hasMessage) 64 else 0

internal enum class BookmarkRowAction { IncidentalContact, Jump, Edit, Delete }

internal fun dispatchBookmarkRowAction(
    action: BookmarkRowAction,
    bookmark: Bookmark,
    onJump: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    when (action) {
        BookmarkRowAction.IncidentalContact -> Unit
        BookmarkRowAction.Jump -> onJump(bookmark.id)
        BookmarkRowAction.Edit -> onEdit(bookmark.id)
        BookmarkRowAction.Delete -> onDelete(bookmark.id)
    }
}

internal fun editedBookmark(bookmark: Bookmark, title: String, note: String): Bookmark = bookmark.copy(
    title = title.trim().takeIf { it.isNotEmpty() },
    note = note.trim().takeIf { it.isNotEmpty() },
)

/** Attachment errors are record-health signals; a linked catalog/media pair can still restore. */
internal fun bookmarkPlaybackEnabled(
    catalogBook: Book?,
    recordBook: RecordBook?,
    attachmentError: Boolean,
): Boolean = catalogBook != null && recordBook != null

internal interface BookmarkPlaybackActions {
    val currentBookId: String?
    suspend fun restore(position: SavedPosition): Result<Unit>
    suspend fun play(book: Book, wholeBookPositionMs: Long): Result<Unit>
}

/** Resolves a bookmark and routes it through restore for the current book or a precise cross-book load. */
internal suspend fun jumpToBookmarkForUi(
    book: Book,
    recordBook: RecordBook,
    bookmark: Bookmark,
    actions: BookmarkPlaybackActions,
): Result<Unit> {
    val resolution = PositionResolver.resolve(bookmark.position, recordBook.layout)
    if (resolution !is PositionResolution.Resolved) {
        return Result.failure(IllegalStateException((resolution as PositionResolution.Unresolved).reason))
    }
    if (actions.currentBookId == book.id) return actions.restore(bookmark.position)

    // The saved whole-book value belongs to the capture layout and may be stale after a
    // catalog refresh. Stable part identity plus offset is the authoritative restore coordinate.
    val wholeBookPositionMs = book.wholeBookPosition(resolution.partIndex, resolution.offsetMs)
    return actions.play(book, wholeBookPositionMs)
}
