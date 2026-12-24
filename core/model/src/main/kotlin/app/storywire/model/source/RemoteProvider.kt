package app.storywire.model.source

import kotlinx.serialization.Serializable

/** A remote catalog protocol supported by the app. */
@Serializable
enum class RemoteProvider {
    AUDIOBOOKSHELF,
    PLEX,
}
