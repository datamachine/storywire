package app.storywire.player.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import app.storywire.player.ui.player.BookLaunch
import androidx.lifecycle.viewModelScope
import app.storywire.player.di.AppContainer
import app.storywire.player.di.appViewModelFactory
import app.storywire.model.Book
import app.storywire.model.OfflineDownloadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LibraryUiState(
    val isLoading: Boolean,
    val books: List<Book>,
)

class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    val uiState: StateFlow<LibraryUiState> = container.libraryRepository.observeBooks()
        .map { LibraryUiState(isLoading = false, books = it) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            LibraryUiState(isLoading = true, books = emptyList()),
        )

    val searchQuery = MutableStateFlow("")

    val downloadedIds: StateFlow<Set<String>> = container.offlineDownloadRepository.observeDownloads()
        .map { downloads -> downloads.filter { it.state == OfflineDownloadState.DOWNLOADED }.mapTo(mutableSetOf()) { it.bookId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _importError = MutableStateFlow<String?>(null)
    val importError: StateFlow<String?> = _importError.asStateFlow()
    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun clearImportError() {
        _importError.value = null
    }

    fun importSingleFile(uri: Uri) {
        if (_isImporting.value) return
        _isImporting.value = true
        viewModelScope.launch {
            try { container.libraryRepository.importSingleFile(uri)
                .onFailure { _importError.value = it.message ?: "Could not import this file" }
            } finally { _isImporting.value = false }
        }
    }

    fun importFolder(treeUri: Uri) {
        if (_isImporting.value) return
        _isImporting.value = true
        viewModelScope.launch {
            try { container.libraryRepository.importFolder(treeUri)
                .onFailure { _importError.value = it.message ?: "Could not import this folder" }
            } finally { _isImporting.value = false }
        }
    }

    fun deleteBook(bookId: String) {
        viewModelScope.launch { container.deleteBook(bookId) }
    }

    internal val playback = BookLaunch(viewModelScope)

    fun playBook(book: Book) {
        playback.start {
            container.playBook(book)
        }
    }

    companion object {
        val factory = appViewModelFactory { LibraryViewModel(it) }
    }
}
