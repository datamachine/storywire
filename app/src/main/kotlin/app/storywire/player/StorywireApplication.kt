package app.storywire.player

import android.app.Application
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import app.storywire.playback.CarSelection
import androidx.work.Configuration
import androidx.work.WorkManager
import app.storywire.player.download.DownloadScheduler
import app.storywire.player.di.AppContainer
import app.storywire.playback.PlaybackServiceDependencies
import app.storywire.playback.RemotePlaybackResolver
import app.storywire.playback.OfflinePlaybackResolver
import app.storywire.model.Book
import app.storywire.model.records.RecordsRepository

class StorywireApplication : Application(), PlaybackServiceDependencies {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Direct user-initiated jobs and WorkManager share Android's job ID space.
        val workConfig = Configuration.Builder()
            .setJobSchedulerJobIdRange(0, DownloadScheduler.JOB_ID_BASE - 1)
            .build()
        WorkManager.initialize(this, workConfig)
        container = AppContainer(this)
        ListeningWidget.observe(container)
    }

    override fun transport() = container.activeTransport.value

    override fun transportChanges() = container.activeTransport

    override fun extendFromHeadset() = container.extendFromHeadset()

    override fun bedtimeVolume() = container.bedtime.map { (it?.volumePercent ?: 100) / 100f }.distinctUntilChanged()

    override fun listeningAudio(bookId: String) = container.listening.settings.map {
        it.profiles[bookId]?.audio ?: it.audio
    }.distinctUntilChanged()

    // The browser and its concurrent cover requests share one live catalog subscription.
    internal val carBooks by lazy {
        container.listening.snapshots.shareIn(
            container.applicationScope,
            SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
            replay = 1,
        )
    }

    override fun carCatalog() = carBooks.map {
        app.storywire.player.catalog.carCatalog(it)
    }.flowOn(Dispatchers.Default)

    override suspend fun carSelection(bookId: String): CarSelection? {
        val entry = container.listening.snapshots.first().find { it.item.id == bookId } ?: return null
        val book = container.libraryRepository.book(bookId)
            ?: entry.summary?.ref?.let { container.remoteConnectionRegistry.prepareBook(it).getOrNull() }
            ?: return null
        return container.resumeSelection(book)
    }

    override suspend fun lastSelection() = container.lastSelection()

    override suspend fun saveCarSpeed(bookId: String, speed: Float) = container.saveCarSpeed(bookId, speed)

    override suspend fun carSearch(query: String) = kotlinx.coroutines.withContext(Dispatchers.Default) {
        app.storywire.player.catalog.carSearch(carBooks.first(), query)
    }

    override fun carQueue(bookId: String) = carBooks.map {
        app.storywire.player.catalog.carQueue(it, bookId)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun showFinishTimes() = container.preferencesStore.showFinishTimes

    override fun remotePlaybackResolver(): RemotePlaybackResolver = container.remoteConnectionRegistry.playbackResolver

    override fun offlinePlaybackResolver(): OfflinePlaybackResolver = container.offlinePlaybackResolver

    override suspend fun onEmbeddedChapters(book: Book, chapters: List<app.storywire.model.Chapter>) {
        container.playbackController.applyEmbeddedChapters(book, chapters)
        try {
            container.libraryRepository.cacheEmbeddedChapters(book, chapters)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            android.util.Log.w("Storywire", "Could not cache embedded chapters")
        }
    }

    override fun onPlaybackStopped() = container.cancelSleepTimer()
    override fun sleepRemainingMs() = container.sleepTimer.remainingMs

    override fun contextRewindEnabled(): Boolean = container.contextRewindEnabled

    override fun recordsRepository(): RecordsRepository = container.recordsRepository

    override suspend fun recordingBook(catalogBookId: String): Book? =
        container.libraryRepository.book(catalogBookId)
}
