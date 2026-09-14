package com.omnitome.app

import android.app.Application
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
        container = AppContainer(this)
    }

    override fun remotePlaybackResolver(): RemotePlaybackResolver = container.remoteConnectionRegistry.playbackResolver

    override fun offlinePlaybackResolver(): OfflinePlaybackResolver = container.offlinePlaybackResolver

    override fun onPlaybackStopped() = container.cancelSleepTimer()

    override fun contextRewindEnabled(): Boolean = container.contextRewindEnabled

    override fun recordsRepository(): RecordsRepository = container.recordsRepository

    override suspend fun recordingBook(catalogBookId: String): Book? =
        container.libraryRepository.book(catalogBookId)
}
