package com.omnitome.app

import android.app.Application
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import com.omnitome.playback.CarSelection
import androidx.work.Configuration
import androidx.work.WorkManager
import com.omnitome.app.download.DownloadScheduler
import com.omnitome.app.di.AppContainer
import com.omnitome.playback.PlaybackServiceDependencies
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.OfflinePlaybackResolver
import com.omnitome.model.Book
import com.omnitome.model.records.RecordsRepository

class OmnitomeApplication : Application(), PlaybackServiceDependencies {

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

    override fun extendFromHeadset() = container.extendFromHeadset()

    override fun bedtimeVolume() = container.bedtime.map { (it?.volumePercent ?: 100) / 100f }.distinctUntilChanged()

    override fun listeningAudio(bookId: String) = container.listening.settings.map {
        it.profiles[bookId]?.audio ?: it.audio
    }.distinctUntilChanged()

    override fun carCatalog() = container.listening.snapshots.map {
        com.omnitome.app.catalog.carCatalog(it)
    }.flowOn(Dispatchers.Default)

    override suspend fun carSelection(bookId: String): CarSelection? {
        val entry = container.listening.snapshots.first().find { it.item.id == bookId } ?: return null
        val book = container.libraryRepository.book(bookId)
            ?: entry.summary?.ref?.let { container.remoteConnectionRegistry.prepareBook(it).getOrNull() }
            ?: return null
        return CarSelection(book, container.bookSpeed(bookId))
    }

    override fun remotePlaybackResolver(): RemotePlaybackResolver = container.remoteConnectionRegistry.playbackResolver

    override fun offlinePlaybackResolver(): OfflinePlaybackResolver = container.offlinePlaybackResolver

    override suspend fun onEmbeddedChapters(book: Book, chapters: List<com.omnitome.model.Chapter>) {
        container.playbackController.applyEmbeddedChapters(book, chapters)
        try {
            container.libraryRepository.cacheEmbeddedChapters(book, chapters)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            android.util.Log.w("Omnitome", "Could not cache embedded chapters")
        }
    }

    override fun onPlaybackStopped() = container.cancelSleepTimer()
    override fun sleepRemainingMs() = container.sleepTimer.remainingMs

    override fun contextRewindEnabled(): Boolean = container.contextRewindEnabled

    override fun recordsRepository(): RecordsRepository = container.recordsRepository

    override suspend fun recordingBook(catalogBookId: String): Book? =
        container.libraryRepository.book(catalogBookId)
}
