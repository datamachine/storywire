package com.omnitome.app.ui.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.omnitome.app.OmnitomeApplication
import com.omnitome.app.di.AppContainer
import com.omnitome.model.Book
import com.omnitome.model.OfflineDownload
import com.omnitome.model.OfflineDownloadState
import com.omnitome.model.OfflineNetworkPolicy
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BookDetailsViewModel(
    private val container: AppContainer,
    private val bookId: String,
) : ViewModel() {

    val book: StateFlow<Book?> = container.libraryRepository.observeBooks()
        .map { list -> list.firstOrNull { it.id == bookId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val download: StateFlow<OfflineDownload?> = container.offlineDownloadRepository
        .observeDownload(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Resumes from saved progress (or the start if none). */
    fun resume() { viewModelScope.launch { book.value?.let { container.playBook(it) } } }

    fun playPart(index: Int) {
        viewModelScope.launch {
            book.value?.let { container.playBook(it, partIndex = index, navigationCause = "part") }
        }
    }

    fun playFromStart() = playAt(0L, "restart")

    fun playAt(positionMs: Long, cause: String = "chapter") {
        viewModelScope.launch {
            val b = book.value ?: return@launch
            container.playBook(b, positionMs, navigationCause = cause)
        }
    }

    fun delete(onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            container.deleteBook(bookId)
            onDeleted()
        }
    }

    fun download() {
        viewModelScope.launch {
            book.value?.let { container.downloadCoordinator.enqueue(it, OfflineNetworkPolicy.UNMETERED) }
        }
    }

    fun pauseDownload() = viewModelScope.launch { container.downloadCoordinator.pause(bookId) }

    fun cancelDownload() = viewModelScope.launch { container.downloadCoordinator.cancel(bookId) }

    fun resumeDownload() = viewModelScope.launch { container.downloadCoordinator.resume(bookId) }

    fun retryDownload() = viewModelScope.launch { container.downloadCoordinator.retry(bookId) }

    fun removeDownload() = viewModelScope.launch { container.downloadCoordinator.remove(bookId) }

    fun toggleDownload() {
        when (download.value?.state) {
            null -> download()
            OfflineDownloadState.QUEUED,
            OfflineDownloadState.WAITING_FOR_WIFI,
            OfflineDownloadState.DOWNLOADING,
            OfflineDownloadState.VERIFYING,
            -> pauseDownload()
            OfflineDownloadState.PAUSED -> resumeDownload()
            OfflineDownloadState.NEEDS_SIGN_IN,
            OfflineDownloadState.FAILED,
            -> retryDownload()
            OfflineDownloadState.DOWNLOADED,
            OfflineDownloadState.REMOVING,
            -> Unit
        }
    }

    companion object {
        fun factory(bookId: String) = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as OmnitomeApplication
                BookDetailsViewModel(app.container, bookId)
            }
        }
    }
}
