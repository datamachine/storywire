package app.storywire.player.ui.details

import androidx.lifecycle.ViewModel
import app.storywire.player.ui.player.BookLaunch
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.storywire.player.StorywireApplication
import app.storywire.player.di.AppContainer
import app.storywire.model.Book
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadState
import app.storywire.model.OfflineNetworkPolicy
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

    internal val playback = BookLaunch(viewModelScope)

    fun resume() = playback.start { container.playBook(checkNotNull(book.value)) }

    fun playPart(index: Int) = playback.start {
        container.playBook(checkNotNull(book.value), partIndex = index, navigationCause = "part")
    }

    fun playFromStart() = playAt(0L, "restart")

    fun playAt(positionMs: Long, cause: String = "chapter") = playback.start {
        container.playBook(checkNotNull(book.value), positionMs, navigationCause = cause)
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
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as StorywireApplication
                BookDetailsViewModel(app.container, bookId)
            }
        }
    }
}
