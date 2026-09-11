package com.omnitome.app

import android.app.Application
import com.omnitome.app.di.AppContainer
import com.omnitome.playback.PlaybackServiceDependencies
import com.omnitome.playback.RemotePlaybackResolver

class OmnitomeApplication : Application(), PlaybackServiceDependencies {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun remotePlaybackResolver(): RemotePlaybackResolver? = container.remotePlaybackResolver
}
