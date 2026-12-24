package app.storywire.model.source

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Narrows the provider-neutral remote-library browser. */
@Serializable
sealed interface RemoteBrowseFilter {
    @Serializable
    @SerialName("all")
    data object All : RemoteBrowseFilter

    @Serializable
    @SerialName("connection")
    data class Connection(val connectionId: String) : RemoteBrowseFilter {
        init {
            require(connectionId.isNotBlank()) { "Connection id must not be blank" }
        }
    }

    @Serializable
    @SerialName("library")
    data class Library(val key: RemoteLibraryKey) : RemoteBrowseFilter
}
