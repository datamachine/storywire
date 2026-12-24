package app.storywire.playback

import androidx.media3.common.C
import androidx.media3.common.Player

internal enum class RecordingSeekKind {
    DEFAULT_CURRENT,
    DEFAULT_MEDIA_ITEM,
    POSITION_CURRENT,
    POSITION_MEDIA_ITEM,
    BACK,
    FORWARD,
    PREVIOUS_MEDIA_ITEM,
    PREVIOUS,
    NEXT_MEDIA_ITEM,
    NEXT,
}

internal data class RecordingSeekRequest(
    val operationId: String,
    val kind: RecordingSeekKind,
    val mediaItemIndex: Int? = null,
    val positionMs: Long? = null,
    val cause: String,
    val recovery: Boolean = false,
    val relatedEventId: String? = null,
    val contextRewindMs: Long? = null,
) {
    init {
        require(operationId.isNotBlank()) { "Navigation operation ID must not be blank" }
        require(cause.isNotBlank()) { "Navigation cause must not be blank" }
    }

    companion object {
        fun absolute(
            operationId: String,
            mediaItemIndex: Int,
            positionMs: Long,
            cause: String,
            recovery: Boolean = false,
            relatedEventId: String? = null,
            contextRewindMs: Long? = null,
        ) = RecordingSeekRequest(
            operationId = operationId,
            kind = RecordingSeekKind.POSITION_MEDIA_ITEM,
            mediaItemIndex = mediaItemIndex,
            positionMs = positionMs,
            cause = cause,
            recovery = recovery,
            relatedEventId = relatedEventId,
            contextRewindMs = contextRewindMs,
        )
    }
}

/** Player navigation values needed to resolve a recording seek without touching Media3. */
internal data class RecordingNavigationState(
    val currentMediaItemIndex: Int,
    val currentPositionMs: Long,
    val currentDurationMs: Long,
    val seekBackIncrementMs: Long,
    val seekForwardIncrementMs: Long,
    val previousMediaItemIndex: Int,
    val nextMediaItemIndex: Int,
    val maxSeekToPreviousPositionMs: Long,
)

internal data class RecordingSeekResolution(
    val mediaItemIndex: Int,
    val offsetMs: Long,
)

/** Resolves the same destination coordinates that the Media3 navigation operation will request. */
internal fun resolveRecordingSeek(
    request: RecordingSeekRequest,
    state: RecordingNavigationState,
): RecordingSeekResolution? {
    val currentIndex = state.currentMediaItemIndex
    val currentPosition = state.currentPositionMs.coerceAtLeast(0L)
    val currentDuration = state.currentDurationMs
    val current = { offsetMs: Long ->
        RecordingSeekResolution(currentIndex, offsetMs.coerceAtLeast(0L))
    }
    return when (request.kind) {
        RecordingSeekKind.DEFAULT_CURRENT -> current(0L)
        RecordingSeekKind.DEFAULT_MEDIA_ITEM ->
            RecordingSeekResolution(requireNotNull(request.mediaItemIndex), 0L)
        RecordingSeekKind.POSITION_CURRENT -> current(requireNotNull(request.positionMs))
        RecordingSeekKind.POSITION_MEDIA_ITEM -> RecordingSeekResolution(
            requireNotNull(request.mediaItemIndex),
            requireNotNull(request.positionMs).coerceAtLeast(0L),
        )
        RecordingSeekKind.BACK -> current(currentPosition - state.seekBackIncrementMs)
        RecordingSeekKind.FORWARD -> {
            val requested = currentPosition + state.seekForwardIncrementMs
            val resolved = if (currentDuration != C.TIME_UNSET) {
                requested.coerceAtMost(currentDuration)
            } else {
                requested
            }
            current(resolved)
        }
        RecordingSeekKind.PREVIOUS_MEDIA_ITEM -> state.previousMediaItemIndex
            .takeUnless { it == C.INDEX_UNSET }
            ?.let { RecordingSeekResolution(it, 0L) }
        RecordingSeekKind.PREVIOUS -> if (
            state.previousMediaItemIndex != C.INDEX_UNSET &&
                currentPosition <= state.maxSeekToPreviousPositionMs
        ) {
            RecordingSeekResolution(state.previousMediaItemIndex, 0L)
        } else {
            current(0L)
        }
        RecordingSeekKind.NEXT_MEDIA_ITEM, RecordingSeekKind.NEXT -> state.nextMediaItemIndex
            .takeUnless { it == C.INDEX_UNSET }
            ?.let { RecordingSeekResolution(it, 0L) }
    }
}
