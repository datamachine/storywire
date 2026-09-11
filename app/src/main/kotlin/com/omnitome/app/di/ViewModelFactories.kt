package com.omnitome.app.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.omnitome.app.OmnitomeApplication

/** Builds a ViewModel factory that injects the manual [AppContainer] from the Application. */
inline fun <reified T : ViewModel> appViewModelFactory(
    crossinline create: (AppContainer) -> T,
): ViewModelProvider.Factory = viewModelFactory {
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as OmnitomeApplication
        create(app.container)
    }
}
