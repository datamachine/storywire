package com.omnitome.app.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.omnitome.data.local.PreferencesStore
import com.omnitome.data.local.createLocalData
import com.omnitome.app.download.DownloadCoordinator
import com.omnitome.app.download.DownloadScheduler
import com.omnitome.app.download.CatalogOfflinePlaybackResolver
import com.omnitome.playback.AccelerometerMotionResetMonitor
import com.omnitome.playback.PlaybackController
import com.omnitome.playback.SleepTimer
import com.omnitome.app.ui.records.RecordsArchiveGateway
import com.omnitome.app.ui.remote.RemoteCatalogGateway
import com.omnitome.app.ui.remote.RemoteLibraryIndexSyncer
import com.omnitome.app.ui.remote.RemoteLibrarySyncCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.omnitome.model.Book
import com.omnitome.model.OfflineNetworkPolicy

/**
 * Manual dependency assembly. Small enough that Hilt would add ceremony without buying anything
 * here; a single container owned by the Application is sufficient.
 */
class AppContainer(context: Context) {

    val appContext = context.applicationContext

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferencesStore = PreferencesStore(appContext)

    private val localData = createLocalData(appContext)

    val libraryRepository = localData.library

    val offlineDownloadRepository = localData.downloads

    val remoteLibraryIndex = localData.remoteIndex
    internal val listening = com.omnitome.app.ui.remote.ListeningCatalog(appContext, applicationScope, remoteLibraryIndex, libraryRepository)

    val offlinePlaybackResolver = CatalogOfflinePlaybackResolver(offlineDownloadRepository)

    private val downloadScheduler = DownloadScheduler(appContext)

    val downloadCoordinator: DownloadCoordinator

    val recordsRepository = localData.records

    val recordLinker = localData.recordLinker

    val archiveGateway = RecordsArchiveGateway(localData.recordsArchive)

    val playbackController = PlaybackController(appContext, applicationScope)

    val sleepTimer = SleepTimer(applicationScope, AccelerometerMotionResetMonitor(appContext))

    private val sleepTimerStarts = SleepTimerStartCoordinator(
        scope = applicationScope,
        readResetOnMovement = { preferencesStore.resetSleepTimerOnMovement.first() },
        startTimer = { durationMs, resetOnMovement ->
            sleepTimer.start(durationMs, resetOnMovement = resetOnMovement) {
                invalidatePendingSleepTimerStart()
                playbackController.pause()
            }
        },
    )

    val sleepTimerStartPending: StateFlow<Boolean> = sleepTimerStarts.isPending

    val remoteConnectionRegistry: RemoteConnectionRegistry

    val remoteCatalogGateway: RemoteCatalogGateway get() = remoteConnectionRegistry

    val remoteLibraryIndexSyncer = RemoteLibraryIndexSyncer(
        index = remoteLibraryIndex,
        fetchPage = { account, libraryId, page -> remoteConnectionRegistry.books(account, libraryId, page) },
    )

    val remoteLibrarySyncCoordinator = RemoteLibrarySyncCoordinator(
        index = remoteLibraryIndex,
        syncer = remoteLibraryIndexSyncer,
        isRefreshAllowed = { key ->
            remoteConnectionRegistry.connections.value.connections.any { status ->
                status.config.connectionId == key.account.connectionId &&
                    status.config.userId == key.account.userId &&
                    key.libraryId in status.config.enabledLibraryIds
            }
        },
        workerScope = applicationScope,
    )

    val skipIntervalMs = preferencesStore.skipIntervalMs.stateIn(applicationScope, SharingStarted.Eagerly, 30_000L)
    @Volatile
    var contextRewindEnabled: Boolean = true
        private set
    private val operations = Mutex()
    private var restored = false

    init {
        remoteConnectionRegistry = RemoteConnectionRegistry(
            context = appContext,
            scope = applicationScope,
            localLibrary = libraryRepository,
            recordsRepository = recordsRepository,
            playbackController = playbackController,
            preserveOfflineBooksForAccount = { connectionId -> downloadCoordinator.preserveCompletedForAccount(connectionId) },
            deleteIndexForAccount = { connectionId -> localData.remoteIndex.deleteForAccount(connectionId) },
            invalidateRefreshesForAccount = remoteLibrarySyncCoordinator::invalidate,
            invalidateRefreshForLibrary = remoteLibrarySyncCoordinator::invalidate,
            allowRefreshesForAccount = remoteLibrarySyncCoordinator::allowAccount,
            allowRefreshForLibrary = remoteLibrarySyncCoordinator::allowLibrary,
        )
        downloadCoordinator = DownloadCoordinator(
            downloads = offlineDownloadRepository,
            backendProvider = { account -> remoteConnectionRegistry.downloadBackend(account) },
            bookProvider = { bookId -> libraryRepository.book(bookId) },
            sourceLabelProvider = remoteConnectionRegistry::downloadSourceLabel,
            onScheduled = { bookId, requiresUnmetered -> downloadScheduler.schedule(bookId, requiresUnmetered) },
            networkAllowed = ::isDownloadNetworkAllowed,
            onCancelled = downloadScheduler::cancel,
        )
        applicationScope.launch {
            preferencesStore.contextRewindEnabled.collect { contextRewindEnabled = it }
        }
        applicationScope.launch {
            var wasPlaying = false
            var lastBookId: String? = null
            playbackController.state.collect { state ->
                playbackController.currentBookId()?.let { lastBookId = it }
                if (wasPlaying && !state.isPlaying && !state.isBuffering) {
                    lastBookId?.let { bookId ->
                        val now = System.currentTimeMillis()
                        libraryRepository.touchLastPlayed(bookId, now)
                        libraryRepository.touchContextRewind(bookId, now)
                    }
                }
                if (!state.isBuffering) wasPlaying = state.isPlaying
            }
        }
        applicationScope.launch {
            downloadCoordinator.reconcile()
            remoteConnectionRegistry.restore()
        }
        applicationScope.launch {
            remoteConnectionRegistry.connections
                .map { state -> state.connections.filter { it.authState == RemoteConnectionAuthState.CONNECTED }.map { it.config.connectionId }.toSet() }
                .distinctUntilChanged()
                .collect { connectionIds ->
                    connectionIds.forEach { connectionId -> downloadCoordinator.scheduleQueued(connectionId) }
                }
        }
    }

    /** Starts the sleep timer to pause playback after [durationMs]. */
    fun startSleepTimer(durationMs: Long) {
        sleepTimerStarts.start(durationMs)
    }

    fun cancelSleepTimer() {
        sleepTimerStarts.cancel()
        sleepTimer.cancel()
    }

    private fun invalidatePendingSleepTimerStart() {
        sleepTimerStarts.cancelPendingStart()
    }

    private fun isDownloadNetworkAllowed(policy: OfflineNetworkPolicy): Boolean {
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return policy == OfflineNetworkPolicy.ANY ||
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Restores the most recently played, unfinished book (paused) on app start. */
    suspend fun restoreLastBook() = operations.withLock {
        remoteConnectionRegistry.awaitRestored()
        playbackController.connect()
        if (restored || playbackController.state.value.isActive) return@withLock
        val books = libraryRepository.observeBooks().first()
        val last = books
            .filter { it.progress?.let { progress -> progress.hasStarted && !progress.isComplete } == true }
            .filter { book ->
                val source = book.sourceRef
                source == null || offlineDownloadRepository.localParts(book.id) != null ||
                    remoteConnectionRegistry.state.value.connections.any { status ->
                    status.authState == RemoteConnectionAuthState.CONNECTED &&
                        status.config.connectionId == source.account.connectionId &&
                        status.config.userId == source.account.userId
                }
            }
            .maxByOrNull { it.lastPlayedAtMs ?: 0L }
            ?: run { restored = true; return@withLock }
        val saved = last.progress
        val originalStart = saved?.positionMs ?: 0L
        val contextLastActiveAt = libraryRepository.contextRewindLastActiveAt(last.id)
        val start = contextRewindResumePosition(
            positionMs = originalStart,
            durationMs = last.totalDurationMs,
            lastPlayedAtMs = contextLastActiveAt,
            nowMs = System.currentTimeMillis(),
            enabled = contextRewindEnabled,
            explicitPosition = false,
        )
        val adjusted = start != originalStart
        playbackController.play(last, start, startPlaying = false,
            resumePartIndex = if (adjusted && last.totalDurationMs != com.omnitome.model.BookMath.UNKNOWN_DURATION_MS) {
                last.partIndexForPosition(start)
            } else saved?.partIndex,
            resumePartPositionMs = if (adjusted) last.offsetInPart(start) else saved?.partPositionMs,
            speed = preferencesStore.defaultSpeed.first()).onFailure { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            // An unavailable book must not block startup. Keep its progress for a manual retry.
            android.util.Log.w("Omnitome", "Could not prepare the last book during startup")
        }
        restored = true
    }

    suspend fun playBook(
        book: Book,
        positionMs: Long? = null,
        partIndex: Int? = null,
        navigationCause: String = "details",
    ) = operations.withLock {
        playbackController.connect()
        val current = checkNotNull(libraryRepository.book(book.id)) { "Book is no longer in the library" }
        val restartCompleted = positionMs == null && partIndex == null && current.progress?.isComplete == true
        val explicitPosition = positionMs != null || partIndex != null || restartCompleted
        if (playbackController.currentBookId() == book.id) {
            when {
                restartCompleted -> playbackController.seekTo(0L, "restart")
                partIndex != null -> playbackController.seekToPart(partIndex, cause = navigationCause)
                positionMs != null -> playbackController.seekTo(positionMs, navigationCause)
            }
            playbackController.play()
            val now = System.currentTimeMillis()
            libraryRepository.touchLastPlayed(current.id, now)
            libraryRepository.touchContextRewind(current.id, now)
            restored = true
            return@withLock
        }
        val originalStart = if (restartCompleted) 0L else positionMs ?: current.progress?.positionMs ?: 0L
        val contextLastActiveAt = libraryRepository.contextRewindLastActiveAt(current.id)
        val start = contextRewindResumePosition(
            positionMs = originalStart,
            durationMs = current.totalDurationMs,
            lastPlayedAtMs = contextLastActiveAt,
            nowMs = System.currentTimeMillis(),
            enabled = contextRewindEnabled,
            explicitPosition = explicitPosition,
        )
        val adjusted = start != originalStart && !explicitPosition
        playbackController.play(current, start,
            resumePartIndex = if (adjusted && current.totalDurationMs != com.omnitome.model.BookMath.UNKNOWN_DURATION_MS) {
                current.partIndexForPosition(start)
            } else partIndex ?: current.progress?.partIndex.takeIf { positionMs == null && !restartCompleted },
            resumePartPositionMs = if (adjusted) current.offsetInPart(start)
            else if (partIndex != null) 0L else current.progress?.partPositionMs.takeIf { positionMs == null && !restartCompleted },
            speed = preferencesStore.defaultSpeed.first(),
            navigationCause = navigationCause,
        ).getOrThrow()
        libraryRepository.touchLastPlayed(current.id, System.currentTimeMillis())
        libraryRepository.touchContextRewind(current.id, System.currentTimeMillis())
        restored = true
    }

    suspend fun deleteBook(bookId: String) = operations.withLock {
        playbackController.connect()
        if (playbackController.currentBookId() == bookId) {
            cancelSleepTimer()
            playbackController.stopAndFlush()
        }
        recordsRepository.detach(setOf(bookId))
        libraryRepository.deleteBook(bookId)
        offlineDownloadRepository.remove(bookId)
    }

    suspend fun clearLibrary() = operations.withLock {
        val bookIds = libraryRepository.observeBooks().first().mapTo(mutableSetOf()) { it.id }
        cancelSleepTimer()
        playbackController.stopAndFlush()
        recordsRepository.detach(bookIds)
        val downloadIds = offlineDownloadRepository.observeDownloads().first().map { it.bookId }
        libraryRepository.clearLibrary()
        downloadIds.forEach { offlineDownloadRepository.remove(it) }
    }
}
