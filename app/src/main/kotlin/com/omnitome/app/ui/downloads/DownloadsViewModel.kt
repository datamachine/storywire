package com.omnitome.app.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.omnitome.app.OmnitomeApplication
import com.omnitome.app.di.AppContainer
import com.omnitome.model.Book
import com.omnitome.model.OfflineDownload
import com.omnitome.model.OfflineDownloadState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DownloadListItem(val download: OfflineDownload, val book: Book?)

data class DownloadStorageState(val offlineBytes: Long, val availableBytes: Long)

class DownloadsViewModel(private val container: AppContainer) : ViewModel() {
    val items: StateFlow<List<DownloadListItem>> = combine(
        container.offlineDownloadRepository.observeDownloads(),
        container.libraryRepository.observeBooks(),
    ) { downloads, books ->
        val byId = books.associateBy(Book::id)
        downloads.map { DownloadListItem(it, byId[it.bookId]) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val storage: StateFlow<DownloadStorageState> = container.offlineDownloadRepository
        .observeDownloads()
        .map { DownloadStorageState(container.offlineDownloadRepository.offlineBytes(), container.offlineDownloadRepository.availableBytes()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadStorageState(0L, 0L))

    fun pause(item: DownloadListItem) {
        viewModelScope.launch { container.downloadCoordinator.pause(item.download.bookId) }
    }

    fun cancel(item: DownloadListItem) {
        viewModelScope.launch { container.downloadCoordinator.cancel(item.download.bookId) }
    }

    fun resume(item: DownloadListItem) {
        viewModelScope.launch { container.downloadCoordinator.resume(item.download.bookId) }
    }

    fun retry(item: DownloadListItem) {
        viewModelScope.launch { container.downloadCoordinator.retry(item.download.bookId) }
    }

    fun remove(item: DownloadListItem) {
        viewModelScope.launch { container.downloadCoordinator.remove(item.download.bookId) }
    }

    fun toggle(item: DownloadListItem) {
        when (item.download.state) {
            OfflineDownloadState.QUEUED,
            OfflineDownloadState.WAITING_FOR_WIFI,
            OfflineDownloadState.DOWNLOADING,
            -> pause(item)
            OfflineDownloadState.PAUSED -> resume(item)
            OfflineDownloadState.FAILED,
            OfflineDownloadState.NEEDS_SIGN_IN,
            -> retry(item)
            else -> Unit
        }
    }

    companion object {
        val factory = viewModelFactory {
            initializer {
                val app = this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as OmnitomeApplication
                DownloadsViewModel(app.container)
            }
        }
    }
}
