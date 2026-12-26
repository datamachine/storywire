package app.storywire.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourcePartRef
import app.storywire.model.Book
import app.storywire.model.TransportSettings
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
    suspend fun onEmbeddedChapters(book: Book, chapters: List<app.storywire.model.Chapter>) {}
    fun carCatalog(): Flow<Map<String, List<CarEntry>>> = emptyFlow()
    suspend fun carSelection(bookId: String): CarSelection? = null
    suspend fun lastSelection(): CarSelection? = null
    suspend fun carSearch(query: String): List<CarEntry> = emptyList()
    suspend fun saveCarSpeed(bookId: String, speed: Float) {}
    fun carQueue(bookId: String): Flow<List<CarEntry>> = emptyFlow()
    fun showFinishTimes(): Flow<Boolean> = emptyFlow()
    fun transport(): TransportSettings = TransportSettings()
    fun transportChanges(): Flow<TransportSettings> = kotlinx.coroutines.flow.flowOf(transport())
    fun extendFromHeadset(): Boolean = false
    fun bedtimeVolume(): Flow<Float> = emptyFlow()
    fun listeningAudio(bookId: String): Flow<app.storywire.model.ListeningAudio> = emptyFlow()

    fun remotePlaybackResolver(): RemotePlaybackResolver?

    fun offlinePlaybackResolver(): OfflinePlaybackResolver? = null

    /** Cancels app-owned timers when the service performs a terminal stop or is torn down. */
    fun onPlaybackStopped() {}

    fun sleepRemainingMs(): Flow<Long> = emptyFlow()

    /** Whether automatic context replay is enabled for transport resumes. */
    fun contextRewindEnabled(): Boolean = false
}
