package app.storywire.model

/**
 * Persisted playback progress for a book. [positionMs] is whole-book-relative.
 */
data class PlaybackProgress(
    val bookId: String,
    val positionMs: Long,
    val durationMs: Long,
    val isComplete: Boolean,
    val updatedAtMs: Long,
    val partIndex: Int? = null,
    val partPositionMs: Long? = null,
) {
    /** Whether playback has started, including a later part selected at offset zero. */
    val hasStarted: Boolean
        get() = positionMs > 0L || (partIndex ?: 0) > 0 || (partPositionMs ?: 0L) > 0L
}
