package app.storywire.player.ui.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.storywire.model.Book
import app.storywire.model.OfflineDownload
import app.storywire.model.OfflineDownloadState
import app.storywire.model.source.BookProgressSyncState
import app.storywire.model.source.ProgressSyncPolicy
import app.storywire.player.StorywireApplication
import app.storywire.player.di.AppContainer
import app.storywire.player.ui.player.BookLaunch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ProgressSyncResolutionState(
    val resolving: Boolean = false,
    val error: String? = null,
)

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

    val syncState: StateFlow<BookProgressSyncState?> = container.progressSyncRepository
        .observe(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _syncResolution = MutableStateFlow(ProgressSyncResolutionState())
    val syncResolution: StateFlow<ProgressSyncResolutionState> = _syncResolution.asStateFlow()

    private val _checkingServerPosition = MutableStateFlow(false)
    val checkingServerPosition: StateFlow<Boolean> = _checkingServerPosition.asStateFlow()

    internal val playback = BookLaunch(viewModelScope)

    init {
        container.requestProgressSync(bookId)
        viewModelScope.launch { recheckInitialServerPosition() }
    }

    /**
     * Audiobookshelf web players can delay persisting a seek. Keep checking briefly while a
     * first-open book still has no position so a delayed server update is not missed.
     */
    private suspend fun recheckInitialServerPosition() {
        val initial = container.libraryRepository.book(bookId) ?: return
        val ref = initial.sourceRef ?: return
        if (!container.remoteConnectionRegistry.isProgressSyncEnabled(ref.account)) return
        val initialProgress = initial.progress
        if (initialProgress != null && (initialProgress.hasStarted || initialProgress.isComplete)) return
        _checkingServerPosition.value = true
        try {
            for (intervalMs in INITIAL_PULL_RETRY_INTERVALS_MS) {
                delay(intervalMs)
                val current = container.libraryRepository.book(bookId) ?: return
                val currentRef = current.sourceRef ?: return
                if (!container.remoteConnectionRegistry.isProgressSyncEnabled(currentRef.account)) return
                val state = container.progressSyncRepository.state(bookId)
                if (state?.conflict != null || state?.lastError != null) return
                val baseline = state?.baseline
                if (
                    baseline != null &&
                    (baseline.isComplete || baseline.positionMs > ProgressSyncPolicy.SYNC_POSITION_TOLERANCE_MS)
                ) {
                    return
                }
                try {
                    container.progressSyncCoordinator.syncBookIfEnabled(bookId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Keep the screen usable; the coordinator records sync errors for display.
                }
            }
        } finally {
            _checkingServerPosition.value = false
        }
    }

    fun resume() = playback.start { container.playBook(checkNotNull(book.value)) }

    fun playPart(index: Int) = playback.start {
        container.playBook(checkNotNull(book.value), partIndex = index, navigationCause = "part")
    }

    fun playFromStart() = playAt(0L, "restart")

    fun playAt(positionMs: Long, cause: String = "chapter") = playback.start {
        container.playBook(checkNotNull(book.value), positionMs, navigationCause = cause)
    }

    fun resolveKeepLocal() = launchResolution {
        container.progressSyncCoordinator.resolveConflictKeepLocal(bookId)
    }

    fun resolveUseServer() = launchResolution {
        container.progressSyncCoordinator.resolveConflictUseServer(bookId)
    }

    fun retryProgressSync() {
        container.requestProgressSync(bookId)
    }

    private fun launchResolution(block: suspend () -> Result<Unit>) {
        if (_syncResolution.value.resolving) return
        viewModelScope.launch {
            _syncResolution.value = ProgressSyncResolutionState(resolving = true)
            val result = try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            _syncResolution.value = result.fold(
                onSuccess = { ProgressSyncResolutionState() },
                onFailure = { error ->
                    ProgressSyncResolutionState(
                        error = error.message ?: "Could not finish syncing this position",
                    )
                },
            )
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
            book.value?.let { container.downloadCoordinator.startDownload(it) }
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
        private val INITIAL_PULL_RETRY_INTERVALS_MS = longArrayOf(1_500L, 1_500L, 2_000L, 3_000L, 4_000L, 5_000L, 4_000L, 4_000L)

        fun factory(bookId: String) = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as StorywireApplication
                BookDetailsViewModel(app.container, bookId)
            }
        }
    }
}
