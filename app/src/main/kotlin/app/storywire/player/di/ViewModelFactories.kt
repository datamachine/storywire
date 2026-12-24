package app.storywire.player.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.storywire.player.StorywireApplication

/** Builds a ViewModel factory that injects the manual [AppContainer] from the Application. */
inline fun <reified T : ViewModel> appViewModelFactory(
    crossinline create: (AppContainer) -> T,
): ViewModelProvider.Factory = viewModelFactory {
    initializer {
        val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as StorywireApplication
        create(app.container)
    }
}
