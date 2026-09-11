package com.omnitome.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourcePartRef

/** Service-owned boundary for authenticated source playback. */
interface RemotePlaybackResolver {
    suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession
    suspend fun closeSession(sessionId: String)
    fun dataSourceFactory(): DataSource.Factory
}

data class ResolvedPlaybackSession(
    val id: String,
    val book: SourceBookRef,
    val parts: List<ResolvedPlaybackPart>,
)

data class ResolvedPlaybackPart(
    val ref: SourcePartRef,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
)

/** Application-to-service dependency seam; the service remains usable without a remote setup. */
interface PlaybackServiceDependencies {
    fun remotePlaybackResolver(): RemotePlaybackResolver?
}
