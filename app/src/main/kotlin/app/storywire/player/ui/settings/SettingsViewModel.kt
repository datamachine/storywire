package app.storywire.player.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.AppContainer
import app.storywire.player.di.appViewModelFactory
import app.storywire.data.local.ThemeMode
import app.storywire.model.OfflineDownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class OfflineStorageSummary(
    val offlineBytes: Long = 0L,
    val partialDownloads: Int = 0,
    val offlineBooks: Int = 0,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val prefs = container.preferencesStore

    val showFinishTimes = prefs.showFinishTimes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setShowFinishTimes(enabled: Boolean) {
        viewModelScope.launch { prefs.setShowFinishTimes(enabled) }
    }

    val defaultSpeed: StateFlow<Float> = prefs.defaultSpeed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1.0f)

    val theme: StateFlow<ThemeMode> = prefs.theme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    val resetSleepTimerOnMovement: StateFlow<Boolean> = prefs.resetSleepTimerOnMovement
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val contextRewindEnabled: StateFlow<Boolean> = prefs.contextRewindEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val storageSummary: StateFlow<OfflineStorageSummary> = container.offlineDownloadRepository
        .observeDownloads()
        .map { downloads ->
            OfflineStorageSummary(
                offlineBytes = container.offlineDownloadRepository.offlineBytes(),
                partialDownloads = downloads.count {
                    it.state != OfflineDownloadState.DOWNLOADED && it.state != OfflineDownloadState.REMOVING
                },
                offlineBooks = downloads.count { it.state == OfflineDownloadState.DOWNLOADED },
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OfflineStorageSummary())

    fun setDefaultSpeed(speed: Float) {
        viewModelScope.launch { prefs.setDefaultSpeed(speed) }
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
