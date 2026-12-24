package app.storywire.playback

import app.storywire.model.records.SavedPosition

/** A service-side snapshot used to derive durable playback transitions. */
data class PlaybackObservation(
    val position: SavedPosition,
    val isPlaying: Boolean,
    val playWhenReady: Boolean,
    val buffering: Boolean,
    val ended: Boolean,
    val stopped: Boolean,
    val reason: String?,
)
