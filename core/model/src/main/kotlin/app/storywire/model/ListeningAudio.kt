package app.storywire.model

import kotlinx.serialization.Serializable

@Serializable
data class ListeningAudio(
    val mono: Boolean = false,
    val clarity: Boolean = false,
    val evenVolume: Boolean = false,
    val shortenSilence: Boolean = false,
    val gainDb: Int = 0,
) {
    init {
        require(gainDb in -12..6)
    }
}
