package com.omnitome.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand
import com.omnitome.model.records.SavedPosition

/** Compact app/service command codec. Bundles contain coordinates and opaque IDs, never books. */
internal object RecordingCommands {
    const val LOAD_BOOK = "com.omnitome.playback.LOAD_BOOK"
    const val SEEK = "com.omnitome.playback.SEEK"
    const val CAPTURE_BOOKMARK = "com.omnitome.playback.CAPTURE_BOOKMARK"
    const val RESTORE = "com.omnitome.playback.RESTORE"
    const val UNDO = "com.omnitome.playback.UNDO"
    const val STOP_AND_FLUSH = "com.omnitome.playback.STOP_AND_FLUSH"
    const val CLEAR_HISTORY = "com.omnitome.playback.CLEAR_HISTORY"

    private const val CATALOG_BOOK_ID = "catalog_book_id"
    private const val RECORD_BOOK_ID = "record_book_id"
    private const val OPERATION_ID = "operation_id"
    private const val PART_ID = "part_id"
    private const val PART_INDEX = "part_index"
    private const val PART_OFFSET_MS = "part_offset_ms"
    private const val WHOLE_BOOK_MS = "whole_book_ms"
    private const val LAYOUT_REVISION = "layout_revision"
    private const val SPEED = "speed"
    private const val START_PLAYING = "start_playing"
    private const val CAUSE = "cause"
    private const val BOOKMARK_ID = "bookmark_id"

    val commands: List<SessionCommand> = listOf(
        LOAD_BOOK,
        SEEK,
        CAPTURE_BOOKMARK,
        RESTORE,
        UNDO,
        STOP_AND_FLUSH,
        CLEAR_HISTORY,
    ).map { SessionCommand(it, Bundle.EMPTY) }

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

    fun seek(operationId: String, partIndex: Int, partOffsetMs: Long, cause: String) = Bundle().apply {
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

    fun success(operationId: String, bookmarkId: String? = null) = Bundle().apply {
        putString(OPERATION_ID, operationId)
        bookmarkId?.let { putString(BOOKMARK_ID, it) }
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
