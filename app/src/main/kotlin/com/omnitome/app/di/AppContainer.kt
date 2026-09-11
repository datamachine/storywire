package com.omnitome.app.di

import android.content.Context
import com.omnitome.data.local.PreferencesStore
import com.omnitome.data.local.createLocalLibraryRepository
import com.omnitome.model.PlaybackProgress
import com.omnitome.playback.PlaybackController
import com.omnitome.playback.PlaybackPolicy
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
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

    val libraryRepository = createLocalLibraryRepository(appContext)

    val playbackController = PlaybackController(appContext, applicationScope)

    /** Set by the connection coordinator once a remote account is authenticated. */
    @Volatile
    var remotePlaybackResolver: RemotePlaybackResolver? = null

    val sleepTimer = SleepTimer(applicationScope)

    val remoteConnectionCoordinator = RemoteConnectionCoordinator(
        context = appContext,
        scope = applicationScope,
        localLibrary = libraryRepository,
        playbackController = playbackController,
        onResolverChanged = { remotePlaybackResolver = it },
        onPlaybackStopped = { sleepTimer.cancel() },
    )

    val skipIntervalMs = preferencesStore.skipIntervalMs.stateIn(applicationScope, SharingStarted.Eagerly, 30_000L)
    private val operations = Mutex()
    private var restored = false

    init {
        remoteConnectionCoordinator.restore()
        // Periodic progress checkpoint while the process lives.
        applicationScope.launch {
            while (true) {
                delay(10_000L)
                checkpointProgress()
            }
        }
        // Checkpoint on pause so a force-kill never loses more than the last pause.
        applicationScope.launch {
            playbackController.state.collect { state ->
                if (state.isActive && !state.isPlaying) checkpointProgress()
            }
        }
    }

    /** Starts the sleep timer to pause playback after [durationMs]. */
    fun startSleepTimer(durationMs: Long) {
        sleepTimer.start(durationMs) { playbackController.pause() }
    }

    /** Persists whole-book progress for whatever book is currently loaded in the player. */
    suspend fun checkpointProgress() {
        val book = playbackController.currentBook.value ?: return
        val state = playbackController.state.value
        if (!state.isActive) return
        try { libraryRepository.updateProgress(
            PlaybackProgress(
                bookId = book.id,
                positionMs = state.wholeBookPositionMs,
                durationMs = book.totalDurationMs,
                isComplete = PlaybackPolicy.isComplete(book, state.wholeBookPositionMs),
                updatedAtMs = System.currentTimeMillis(),
                partIndex = state.currentPartIndex,
                partPositionMs = state.currentPartPositionMs,
            ),
        ) } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) { android.util.Log.w("Omnitome", "Progress checkpoint failed", error) }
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
            speed = preferencesStore.defaultSpeed.first())
        restored = true
    }

    suspend fun playBook(book: Book, positionMs: Long? = null, partIndex: Int? = null) = operations.withLock {
        playbackController.connect()
        checkpointProgress()
        val current = libraryRepository.book(book.id) ?: return@withLock
        val restartCompleted = positionMs == null && partIndex == null && current.progress?.isComplete == true
        if (positionMs == null && partIndex == null && !restartCompleted && playbackController.currentBookId() == book.id) {
            playbackController.play()
            return@withLock
        }
        libraryRepository.touchLastPlayed(current.id, System.currentTimeMillis())
        playbackController.play(current, if (restartCompleted) 0L else positionMs ?: current.progress?.positionMs ?: 0L,
            resumePartIndex = partIndex ?: current.progress?.partIndex.takeIf { positionMs == null && !restartCompleted },
            resumePartPositionMs = if (partIndex != null) 0L else current.progress?.partPositionMs.takeIf { positionMs == null && !restartCompleted },
            speed = preferencesStore.defaultSpeed.first())
        restored = true
    }

    suspend fun deleteBook(bookId: String) = operations.withLock {
        if (playbackController.currentBookId() == bookId) {
            sleepTimer.cancel()
            playbackController.stop()
        }
        libraryRepository.deleteBook(bookId)
    }

    suspend fun clearLibrary() = operations.withLock {
        sleepTimer.cancel()
        playbackController.stop()
        libraryRepository.clearLibrary()
    }
}
