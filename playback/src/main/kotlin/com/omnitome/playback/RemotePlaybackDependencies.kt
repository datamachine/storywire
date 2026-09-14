package com.omnitome.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourcePartRef
import com.omnitome.model.Book

/** Service-owned boundary for authenticated source playback. */
interface RemotePlaybackResolver {
    suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession
    suspend fun closeSession(session: ResolvedPlaybackSession)
}

/** Optional app-owned resolver for verified complete offline manifests. */
interface OfflinePlaybackResolver {
    suspend fun localParts(book: Book): List<Uri>?
}

data class ResolvedPlaybackSession(
    val id: String,
    val book: SourceBookRef,
    val parts: List<ResolvedPlaybackPart>,
    /** Credentials and endpoint validation captured when this particular session was opened. */
    val dataSourceFactory: DataSource.Factory,
)

data class ResolvedPlaybackPart(
    val ref: SourcePartRef,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
)

/** Application-to-service dependency seam; remote playback remains optional. */
interface PlaybackServiceDependencies : PlaybackRecordDependencies {
    fun remotePlaybackResolver(): RemotePlaybackResolver?

    fun offlinePlaybackResolver(): OfflinePlaybackResolver? = null

    /** Cancels app-owned timers when the service performs a terminal stop or is torn down. */
    fun onPlaybackStopped() {}

    /** Whether automatic context replay is enabled for transport resumes. */
    fun contextRewindEnabled(): Boolean = false
}
