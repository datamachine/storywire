package app.storywire.model

import android.net.Uri
import app.storywire.model.source.SourcePartRef

/**
 * A playable resource. The playback layer consumes this without caring whether the bytes come
 * from a local `content://`/`file://` URI or an authenticated remote HTTP stream.
 */
sealed interface PlaybackResource {
    data class Local(val uri: Uri) : PlaybackResource

    /** Authenticated bytes are resolved by the service from this stable reference. */
    data class Source(val ref: SourcePartRef) : PlaybackResource
}
