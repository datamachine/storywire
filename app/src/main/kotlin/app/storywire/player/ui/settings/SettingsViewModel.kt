package app.storywire.player.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.AppContainer
import app.storywire.player.di.appViewModelFactory
import app.storywire.data.local.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val prefs = container.preferencesStore

    val showFinishTimes = prefs.showFinishTimes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setShowFinishTimes(enabled: Boolean) {
        viewModelScope.launch { prefs.setShowFinishTimes(enabled) }
    }

    val defaultSpeed: StateFlow<Float> = prefs.defaultSpeed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1.0f)

    val skipIntervalMs: StateFlow<Long> = prefs.skipIntervalMs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 30_000L)

    val theme: StateFlow<ThemeMode> = prefs.theme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    val resetSleepTimerOnMovement: StateFlow<Boolean> = prefs.resetSleepTimerOnMovement
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val contextRewindEnabled: StateFlow<Boolean> = prefs.contextRewindEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setDefaultSpeed(speed: Float) {
        viewModelScope.launch { prefs.setDefaultSpeed(speed) }
    }

    fun setSkipIntervalMs(ms: Long) {
        viewModelScope.launch { prefs.setSkipIntervalMs(ms) }
    }

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { prefs.setTheme(mode) }
    }

    fun setResetSleepTimerOnMovement(enabled: Boolean) {
        viewModelScope.launch { prefs.setResetSleepTimerOnMovement(enabled) }
    }

    fun setContextRewindEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setContextRewindEnabled(enabled) }
    }

    fun clearLibrary() {
        viewModelScope.launch { container.clearLibrary() }
    }

    companion object {
        val factory = appViewModelFactory { SettingsViewModel(it) }
    }
}
