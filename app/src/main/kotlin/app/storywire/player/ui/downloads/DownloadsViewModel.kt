package app.storywire.player.ui.downloads

import app.storywire.data.local.damagedPartNumbers
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.storywire.player.StorywireApplication
import app.storywire.player.di.AppContainer
import app.storywire.model.Book
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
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
        .flowOn(kotlinx.coroutines.Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadStorageState(0L, 0L))

    private val check = kotlinx.coroutines.flow.MutableStateFlow<TravelStatus>(TravelStatus.Idle)
    internal val verification: StateFlow<TravelStatus> = check

    fun verifyDownloads() {
        if (check.value == TravelStatus.Checking) return
        val snapshot = items.value
        check.value = TravelStatus.Checking
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val checks = snapshot.map { item ->
                val book = item.book
                val row = item.download
                val title = book?.title ?: "Unlisted book"
                try {
                    val repository = container.offlineDownloadRepository
                    when {
                        book == null -> TravelCheck(title, "Book information missing")
                        row.state != OfflineDownloadState.DOWNLOADED && row.errorCategory != "MISSING_FILE" ->
                            TravelCheck(title, "Incomplete · ${row.completedParts} of ${row.totalParts} parts")
                        !container.downloadCoordinator.verify(book) -> {
                            val damaged = repository.damagedPartNumbers(book, row.generation)
                            TravelCheck(title, if (damaged.isEmpty()) "Check download status"
                                else "Missing or damaged parts · " + damaged.joinToString())
                        }
                        repository.find(book.id)?.generation != row.generation -> TravelCheck(title, "Download changed")
                        else -> {
                            val cover = book.cover?.takeIf { it.scheme == "file" || it.scheme == "content" }
                            val available = try {
                                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                if (cover != null) container.appContext.contentResolver.openInputStream(cover)?.use {
                                    android.graphics.BitmapFactory.decodeStream(it, null, options)
                                }
                                options.outWidth > 0 && options.outHeight > 0
                            } catch (_: java.io.IOException) { false } catch (_: SecurityException) { false }
                            TravelCheck(title, null, book.totalDurationMs, row.bytesDownloaded, book.chapters.size, available)
                        }
                    }
                } catch (_: SecurityException) {
                    TravelCheck(title, "Audio access denied")
                } catch (_: java.io.IOException) {
                    TravelCheck(title, "Could not read audio")
                }
            }
            check.value = TravelStatus.Report(checks)
        }
    }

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
                val app = this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as StorywireApplication
                DownloadsViewModel(app.container)
            }
        }
    }
}
