package com.omnitome.playback

import android.os.Bundle
import com.omnitome.model.Book
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef

internal object RemotePlaybackCommands {
    const val PLAY_SOURCE = "com.omnitome.playback.PLAY_SOURCE"

    private const val CONNECTION_ID = "connection_id"
    private const val USER_ID = "user_id"
    private const val LIBRARY_ID = "library_id"
    private const val ITEM_ID = "item_id"
    private const val TITLE = "title"
    private const val AUTHOR = "author"
    private const val PART_INDEX = "part_index"
    private const val PART_OFFSET_MS = "part_offset_ms"
    private const val SPEED = "speed"
    private const val START_PLAYING = "start_playing"

    fun fromBook(book: Book, partIndex: Int, partOffsetMs: Long, speed: Float, startPlaying: Boolean): Bundle {
        val ref = requireNotNull(book.sourceRef) { "Source book reference is required" }
        return Bundle().apply {
            putString(CONNECTION_ID, ref.account.connectionId)
            putString(USER_ID, ref.account.userId)
            putString(LIBRARY_ID, ref.libraryId)
            putString(ITEM_ID, ref.itemId)
            putString(TITLE, book.title)
            putString(AUTHOR, book.author)
            putInt(PART_INDEX, partIndex)
            putLong(PART_OFFSET_MS, partOffsetMs)
            putFloat(SPEED, speed)
            putBoolean(START_PLAYING, startPlaying)
        }
    }

    fun parse(bundle: Bundle): Request = Request(
        ref = SourceBookRef(
            account = SourceAccount(
                connectionId = requireNotNull(bundle.getString(CONNECTION_ID)),
                userId = requireNotNull(bundle.getString(USER_ID)),
            ),
            libraryId = requireNotNull(bundle.getString(LIBRARY_ID)),
            itemId = requireNotNull(bundle.getString(ITEM_ID)),
        ),
        title = requireNotNull(bundle.getString(TITLE)),
        author = bundle.getString(AUTHOR),
        partIndex = bundle.getInt(PART_INDEX),
        partOffsetMs = bundle.getLong(PART_OFFSET_MS).coerceAtLeast(0L),
        speed = bundle.getFloat(SPEED, 1f).coerceIn(0.25f, 4f),
        startPlaying = bundle.getBoolean(START_PLAYING, true),
    )

    data class Request(
        val ref: SourceBookRef,
        val title: String,
        val author: String?,
        val partIndex: Int,
        val partOffsetMs: Long,
        val speed: Float,
        val startPlaying: Boolean,
    )
}
