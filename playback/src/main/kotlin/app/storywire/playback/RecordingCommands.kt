package app.storywire.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand
import app.storywire.model.records.SavedPosition

/** Authoritative destination returned after the service has installed a new playlist. */
internal data class RecordingNavigationDestination(
    val catalogBookId: String,
    val recordBookId: String,
    val partIndex: Int,
    val partPositionMs: Long,
    val wholeBookPositionMs: Long,
    val wasPlaying: Boolean,
)

/** Compact app/service command codec. Bundles contain coordinates and opaque IDs, never books. */
internal object RecordingCommands {
    const val LOAD_BOOK = "app.storywire.playback.LOAD_BOOK"
    const val SEEK = "app.storywire.playback.SEEK"
    const val CAPTURE_BOOKMARK = "app.storywire.playback.CAPTURE_BOOKMARK"
    const val RESTORE = "app.storywire.playback.RESTORE"
    const val UNDO = "app.storywire.playback.UNDO"
    const val STOP_AND_FLUSH = "app.storywire.playback.STOP_AND_FLUSH"
    const val CLEAR_HISTORY = "app.storywire.playback.CLEAR_HISTORY"
    /** Service-to-app notification for a completed external player navigation. */
    const val NAVIGATION_COMPLETED = "app.storywire.playback.NAVIGATION_COMPLETED"

    private const val CATALOG_BOOK_ID = "catalog_book_id"
    private const val RECORD_BOOK_ID = "record_book_id"
    private const val OPERATION_ID = "operation_id"
    private const val EXPECTED_CATALOG_BOOK_ID = "expected_catalog_book_id"
    private const val AUTOMATIC = "automatic"
    private const val EXPECTED_UPDATED_AT = "expected_updated_at"
    private const val STOP_APPLIED = "stop_applied"
    private const val PART_ID = "part_id"
    private const val PART_INDEX = "part_index"
    private const val PART_OFFSET_MS = "part_offset_ms"
    private const val WHOLE_BOOK_MS = "whole_book_ms"
    private const val LAYOUT_REVISION = "layout_revision"
    private const val SPEED = "speed"
    private const val START_PLAYING = "start_playing"
    private const val CAUSE = "cause"
    private const val BOOKMARK_ID = "bookmark_id"
    private const val WHOLE_BOOK_POSITION_MS = "whole_book_position_ms"
    private const val EVENT_CAUSE = "event_cause"
    private const val EVENT_ID = "event_id"
    private const val WAS_PLAYING = "was_playing"
    private const val CONTEXT_REWIND_MS = "context_rewind_ms"

    val commands: List<SessionCommand> = listOf(
        LOAD_BOOK,
        SEEK,
        CAPTURE_BOOKMARK,
        RESTORE,
        UNDO,
        STOP_AND_FLUSH,
        CLEAR_HISTORY,
        NAVIGATION_COMPLETED,
    ).map { SessionCommand(it, Bundle()) }

    fun loadBook(
        catalogBookId: String,
        operationId: String,
        partIndex: Int,
        partOffsetMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ) = Bundle().apply {
        putString(CATALOG_BOOK_ID, required(catalogBookId, "catalog book ID"))
        putString(OPERATION_ID, required(operationId, "operation ID"))
        putInt(PART_INDEX, partIndex.coerceAtLeast(0))
        putLong(PART_OFFSET_MS, partOffsetMs.coerceAtLeast(0L))
        putFloat(SPEED, speed.coerceIn(0.25f, 4f))
        putBoolean(START_PLAYING, startPlaying)
    }

    fun automatic(bundle: Bundle): Boolean = bundle.getBoolean(AUTOMATIC)
    fun expectedUpdatedAtMs(bundle: Bundle): Long? =
        if (bundle.containsKey(EXPECTED_UPDATED_AT)) bundle.getLong(EXPECTED_UPDATED_AT) else null

    fun seek(
        operationId: String,
        partIndex: Int,
        partOffsetMs: Long,
        cause: String,
        expectedBookId: String? = null,
        automatic: Boolean = false,
        expectedUpdatedAtMs: Long? = null,
    ) = Bundle().apply {
        expectedBookId?.let { putString(EXPECTED_CATALOG_BOOK_ID, it) }
        if (automatic) putBoolean(AUTOMATIC, true)
        expectedUpdatedAtMs?.let { putLong(EXPECTED_UPDATED_AT, it) }
        putString(OPERATION_ID, required(operationId, "operation ID"))
        putInt(PART_INDEX, partIndex.coerceAtLeast(0))
        putLong(PART_OFFSET_MS, partOffsetMs.coerceAtLeast(0L))
        putString(CAUSE, required(cause, "seek cause"))
    }

    fun captureBookmark(operationId: String) = Bundle().apply {
        putString(OPERATION_ID, required(operationId, "operation ID"))
    }

    fun operation(operationId: String) = Bundle().apply {
        putString(OPERATION_ID, required(operationId, "operation ID"))
    }
    fun stopAndFlush(operationId: String, expectedCatalogBookId: String? = null) = operation(operationId).apply { expectedCatalogBookId?.let { putString(EXPECTED_CATALOG_BOOK_ID, required(it, "expected catalog book ID")) } }
    fun expectedCatalogBookId(bundle: Bundle): String? = bundle.getString(EXPECTED_CATALOG_BOOK_ID)?.takeIf { it.isNotBlank() }
    fun stopApplied(bundle: Bundle): Boolean = bundle.getBoolean(STOP_APPLIED, false)
    fun stopResult(operationId: String, applied: Boolean) = success(operationId).apply { putBoolean(STOP_APPLIED, applied) }

    fun restore(operationId: String, position: SavedPosition) = Bundle().apply {
        putString(OPERATION_ID, required(operationId, "operation ID"))
        putString(RECORD_BOOK_ID, required(position.recordBookId, "record book ID"))
        putString(PART_ID, required(position.partId, "part ID"))
        putLong(PART_OFFSET_MS, position.offsetMs.coerceAtLeast(0L))
        position.wholeBookMs?.let { putLong(WHOLE_BOOK_MS, it.coerceAtLeast(0L)) }
        putString(LAYOUT_REVISION, required(position.layoutRevision, "layout revision"))
    }

    fun clearHistory(recordBookId: String) = Bundle().apply {
        putString(RECORD_BOOK_ID, required(recordBookId, "record book ID"))
    }

    fun navigationCompleted(event: PlaybackNavigationEvent) = Bundle().apply {
        putString(CATALOG_BOOK_ID, required(event.bookId, "catalog book ID"))
        event.recordBookId?.let { putString(RECORD_BOOK_ID, required(it, "record book ID")) }
        putString(EVENT_CAUSE, required(event.cause, "navigation cause"))
        putLong(WHOLE_BOOK_POSITION_MS, event.wholeBookPositionMs.coerceAtLeast(0L))
        putInt(PART_INDEX, event.partIndex.coerceAtLeast(0))
        putLong(PART_OFFSET_MS, event.partPositionMs.coerceAtLeast(0L))
        putString(EVENT_ID, required(event.eventId, "event ID"))
        putBoolean(WAS_PLAYING, event.wasPlaying)
        event.contextRewindMs?.let { putLong(CONTEXT_REWIND_MS, it.coerceAtLeast(0L)) }
    }

    fun navigationCompleted(bundle: Bundle): PlaybackNavigationEvent = PlaybackNavigationEvent(
        bookId = catalogBookId(bundle),
        recordBookId = bundle.getString(RECORD_BOOK_ID)?.takeIf { it.isNotBlank() },
        cause = required(bundle.getString(EVENT_CAUSE), "navigation cause"),
        wholeBookPositionMs = bundle.getLong(WHOLE_BOOK_POSITION_MS).coerceAtLeast(0L),
        partIndex = partIndex(bundle),
        partPositionMs = partOffsetMs(bundle),
        eventId = required(bundle.getString(EVENT_ID), "event ID"),
        wasPlaying = bundle.getBoolean(WAS_PLAYING, false),
        contextRewindMs = bundle.getLong(CONTEXT_REWIND_MS).takeIf { bundle.containsKey(CONTEXT_REWIND_MS) },
    )

    fun success(
        operationId: String,
        bookmarkId: String? = null,
        navigation: RecordingNavigationDestination? = null,
    ) = Bundle().apply {
        putString(OPERATION_ID, operationId)
        bookmarkId?.let { putString(BOOKMARK_ID, it) }
        navigation?.let {
            putString(CATALOG_BOOK_ID, required(it.catalogBookId, "catalog book ID"))
            putString(RECORD_BOOK_ID, required(it.recordBookId, "record book ID"))
            putInt(PART_INDEX, it.partIndex.coerceAtLeast(0))
            putLong(PART_OFFSET_MS, it.partPositionMs.coerceAtLeast(0L))
            putLong(WHOLE_BOOK_POSITION_MS, it.wholeBookPositionMs.coerceAtLeast(0L))
            putBoolean(WAS_PLAYING, it.wasPlaying)
        }
    }

    fun navigationDestination(bundle: Bundle): RecordingNavigationDestination? {
        if (!bundle.containsKey(RECORD_BOOK_ID) || !bundle.containsKey(WHOLE_BOOK_POSITION_MS)) return null
        return RecordingNavigationDestination(
            catalogBookId = catalogBookId(bundle),
            recordBookId = recordBookId(bundle),
            partIndex = partIndex(bundle),
            partPositionMs = partOffsetMs(bundle),
            wholeBookPositionMs = bundle.getLong(WHOLE_BOOK_POSITION_MS).coerceAtLeast(0L),
            wasPlaying = bundle.getBoolean(WAS_PLAYING, false),
        )
    }

    fun catalogBookId(bundle: Bundle): String = required(bundle.getString(CATALOG_BOOK_ID), "catalog book ID")
    fun recordBookId(bundle: Bundle): String = required(bundle.getString(RECORD_BOOK_ID), "record book ID")
    fun operationId(bundle: Bundle): String = required(bundle.getString(OPERATION_ID), "operation ID")
    fun partIndex(bundle: Bundle): Int = bundle.getInt(PART_INDEX).coerceAtLeast(0)
    fun partOffsetMs(bundle: Bundle): Long = bundle.getLong(PART_OFFSET_MS).coerceAtLeast(0L)
    fun speed(bundle: Bundle): Float = bundle.getFloat(SPEED, 1f).coerceIn(0.25f, 4f)
    fun startPlaying(bundle: Bundle): Boolean = bundle.getBoolean(START_PLAYING, true)
    fun cause(bundle: Bundle): String = required(bundle.getString(CAUSE), "seek cause")
    fun bookmarkId(bundle: Bundle): String = required(bundle.getString(BOOKMARK_ID), "bookmark ID")

    fun savedPosition(bundle: Bundle): SavedPosition = SavedPosition(
        recordBookId = recordBookId(bundle),
        partId = required(bundle.getString(PART_ID), "part ID"),
        offsetMs = partOffsetMs(bundle),
        wholeBookMs = bundle.getLong(WHOLE_BOOK_MS).takeIf { bundle.containsKey(WHOLE_BOOK_MS) },
        layoutRevision = required(bundle.getString(LAYOUT_REVISION), "layout revision"),
    )

    private fun required(value: String?, label: String): String =
        requireNotNull(value?.takeIf { it.isNotBlank() }) { "Missing $label" }
}
