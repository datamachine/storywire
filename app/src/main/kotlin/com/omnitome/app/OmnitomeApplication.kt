package com.omnitome.app

import android.app.Application
import com.omnitome.app.di.AppContainer

class OmnitomeApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
