package com.omnitome.model

import android.net.Uri

/**
 * A playable resource. The playback layer consumes this without caring whether the bytes come
 * from a local `content://`/`file://` URI or an authenticated remote HTTP stream.
 */
sealed interface PlaybackResource {
    val uri: Uri

    data class Local(override val uri: Uri) : PlaybackResource

    data class Remote(
        override val uri: Uri,
        val headers: Map<String, String> = emptyMap(),
    ) : PlaybackResource
}
