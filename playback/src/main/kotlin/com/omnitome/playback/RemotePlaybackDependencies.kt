package com.omnitome.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourcePartRef
import com.omnitome.model.Book
import com.omnitome.model.TransportSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Service-owned boundary for authenticated source playback. */
interface RemotePlaybackResolver {
    suspend fun openBook(ref: SourceBookRef): ResolvedPlaybackSession
    suspend fun closeSession(session: ResolvedPlaybackSession)
}

/** Optional app-owned resolver for verified complete offline manifests. */
interface OfflinePlaybackResolver {
    fun completedGeneration(id: String): Flow<String?> = emptyFlow()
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
    suspend fun onEmbeddedChapters(book: Book, chapters: List<com.omnitome.model.Chapter>) {}
    fun carCatalog(): Flow<Map<String, List<CarEntry>>> = emptyFlow()
    suspend fun carSelection(bookId: String): CarSelection? = null
    fun transport(): TransportSettings = TransportSettings()
    fun extendFromHeadset(): Boolean = false
    fun bedtimeVolume(): Flow<Float> = emptyFlow()
    fun listeningAudio(bookId: String): Flow<com.omnitome.model.ListeningAudio> = emptyFlow()

    fun remotePlaybackResolver(): RemotePlaybackResolver?

    fun offlinePlaybackResolver(): OfflinePlaybackResolver? = null

    /** Cancels app-owned timers when the service performs a terminal stop or is torn down. */
    fun onPlaybackStopped() {}

    fun sleepRemainingMs(): Flow<Long> = emptyFlow()

    /** Whether automatic context replay is enabled for transport resumes. */
    fun contextRewindEnabled(): Boolean = false
}
