package com.omnitome.app.di

import android.content.Context
import com.omnitome.data.local.PreferencesStore
import com.omnitome.data.local.createLocalData
import com.omnitome.playback.AccelerometerMotionResetMonitor
import com.omnitome.playback.PlaybackController
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.SleepTimer
import com.omnitome.app.ui.records.RecordsArchiveGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import com.omnitome.model.Book

/**
 * Manual dependency assembly. Small enough that Hilt would add ceremony without buying anything
 * here; a single container owned by the Application is sufficient.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val preferencesStore = PreferencesStore(appContext)

    private val localData = createLocalData(appContext)

    val libraryRepository = localData.library

    val recordsRepository = localData.records

    val recordLinker = localData.recordLinker

    val archiveGateway = RecordsArchiveGateway(localData.recordsArchive)

    val playbackController = PlaybackController(appContext, applicationScope)

    /** Set by the connection coordinator once a remote account is authenticated. */
    @Volatile
    var remotePlaybackResolver: RemotePlaybackResolver? = null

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

    val remoteConnectionCoordinator = RemoteConnectionCoordinator(
        context = appContext,
        scope = applicationScope,
        localLibrary = libraryRepository,
        recordsRepository = recordsRepository,
        playbackController = playbackController,
        onResolverChanged = { remotePlaybackResolver = it },
        onPlaybackStopped = ::cancelSleepTimer,
    )

    val skipIntervalMs = preferencesStore.skipIntervalMs.stateIn(applicationScope, SharingStarted.Eagerly, 30_000L)
    private val operations = Mutex()
    private var restored = false

    init { remoteConnectionCoordinator.restore() }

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

    /** Restores the most recently played, unfinished book (paused) on app start. */
    suspend fun restoreLastBook() = operations.withLock {
        remoteConnectionCoordinator.awaitRestored()
        playbackController.connect()
        if (restored || playbackController.state.value.isActive) return@withLock
        val books = libraryRepository.observeBooks().first()
        val last = books
            .filter { it.progress?.let { progress -> progress.hasStarted && !progress.isComplete } == true }
            .filter { it.sourceRef == null || remoteConnectionCoordinator.state.value.isConnected }
            .maxByOrNull { it.lastPlayedAtMs ?: 0L }
            ?: run { restored = true; return@withLock }
        val start = last.progress?.positionMs ?: 0L
        playbackController.play(last, start, startPlaying = false,
            resumePartIndex = last.progress?.partIndex, resumePartPositionMs = last.progress?.partPositionMs,
            speed = preferencesStore.defaultSpeed.first()).getOrThrow()
        restored = true
    }

    suspend fun playBook(
        book: Book,
        positionMs: Long? = null,
        partIndex: Int? = null,
        navigationCause: String = "details",
    ) = operations.withLock {
        playbackController.connect()
        val current = libraryRepository.book(book.id) ?: return@withLock
        val restartCompleted = positionMs == null && partIndex == null && current.progress?.isComplete == true
        if (playbackController.currentBookId() == book.id) {
            when {
                restartCompleted -> playbackController.seekTo(0L, "restart")
                partIndex != null -> playbackController.seekToPart(partIndex, cause = navigationCause)
                positionMs != null -> playbackController.seekTo(positionMs, navigationCause)
            }
            playbackController.play()
            libraryRepository.touchLastPlayed(current.id, System.currentTimeMillis())
            restored = true
            return@withLock
        }
        libraryRepository.touchLastPlayed(current.id, System.currentTimeMillis())
        playbackController.play(current, if (restartCompleted) 0L else positionMs ?: current.progress?.positionMs ?: 0L,
            resumePartIndex = partIndex ?: current.progress?.partIndex.takeIf { positionMs == null && !restartCompleted },
            resumePartPositionMs = if (partIndex != null) 0L else current.progress?.partPositionMs.takeIf { positionMs == null && !restartCompleted },
            speed = preferencesStore.defaultSpeed.first(),
            navigationCause = navigationCause,
        ).getOrThrow()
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
    }

    suspend fun clearLibrary() = operations.withLock {
        val bookIds = libraryRepository.observeBooks().first().mapTo(mutableSetOf()) { it.id }
        cancelSleepTimer()
        playbackController.stopAndFlush()
        recordsRepository.detach(bookIds)
        libraryRepository.clearLibrary()
    }
}
