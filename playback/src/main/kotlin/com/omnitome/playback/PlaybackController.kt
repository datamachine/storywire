package com.omnitome.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.omnitome.model.Book
import com.omnitome.model.BookMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The UI's client to the playback service. Wraps a [MediaController] and exposes a whole-book
 * [PlaybackState] flow plus commands. All book-relative math is computed here from the current
 * [Book]; the ExoPlayer/controller only ever sees part indices and offsets.
 */
@UnstableApi
class PlaybackController(context: Context, private val scope: CoroutineScope) {

    private val appContext = context.applicationContext
    private var controller: MediaController? = null
    private val connectionMutex = Mutex()
    private var pollingJob: Job? = null
    private val _currentBook = MutableStateFlow<Book?>(null)
    val currentBook: StateFlow<Book?> = _currentBook.asStateFlow()

    private val _state = MutableStateFlow(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    suspend fun connect() = connectionMutex.withLock {
        if (controller != null) return@withLock
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val controller = MediaController.Builder(appContext, token).buildAsync().await()
        this.controller = controller
        controller.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = updateState()
            override fun onPlaybackStateChanged(playbackState: Int) = updateState()
            override fun onIsPlayingChanged(isPlaying: Boolean) = updateState()
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = updateState()
            override fun onPlayerError(error: PlaybackException) = updateState()
            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) = updateState()
        })
        updateState()
        // Media3 only fires onEvents on discrete state changes, not on continuous position
        // ticks, so poll the current position to keep the scrubber/elapsed time fresh.
        pollingJob = scope.launch {
            while (true) {
                delay(500)
                updateState()
            }
        }
    }

    fun release() {
        pollingJob?.cancel()
        pollingJob = null
        controller?.release()
        controller = null
        _currentBook.value = null
        _state.value = PlaybackState.Idle
    }

    /** Loads [book] and seeks to [startPositionMs] (whole-book-relative). */
    fun play(book: Book, startPositionMs: Long = 0L, startPlaying: Boolean = true,
             resumePartIndex: Int? = null, resumePartPositionMs: Long? = null, speed: Float = 1f) {
        val c = controller ?: return
        if (book.parts.isEmpty()) return
        _currentBook.value = book
        val sourceRef = book.sourceRef
        if (sourceRef != null) {
            val partIndex = resumePartIndex?.coerceIn(0, book.parts.lastIndex) ?: book.partIndexForPosition(startPositionMs)
            val offset = resumePartPositionMs?.coerceAtLeast(0L) ?: book.offsetInPart(startPositionMs)
            scope.launch {
                val result = c.sendCustomCommand(
                    SessionCommand(RemotePlaybackCommands.PLAY_SOURCE, Bundle.EMPTY),
                    RemotePlaybackCommands.fromBook(book, partIndex, offset, speed, startPlaying),
                ).await()
                if (result.resultCode != SessionResult.RESULT_SUCCESS) {
                    updateState()
                }
            }
            return
        }
        c.setMediaItems(MediaItems.forBook(book))
        val partIndex = resumePartIndex?.coerceIn(0, book.parts.lastIndex) ?: book.partIndexForPosition(startPositionMs)
        val offset = resumePartPositionMs?.coerceAtLeast(0L) ?: book.offsetInPart(startPositionMs)
        c.setPlaybackSpeed(speed)
        c.prepare()
        c.seekTo(partIndex, offset)
        c.playWhenReady = startPlaying
        updateState()
    }

    fun playPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun pause() = controller?.pause()

    fun play() = controller?.play()

    fun stop() {
        _currentBook.value = null
        controller?.stop()
        controller?.clearMediaItems()
        _state.value = PlaybackState.Idle
    }

    fun retry() {
        val c = controller ?: return
        val book = _currentBook.value
        val sourceRef = book?.sourceRef
        if (book == null || sourceRef == null) {
            c.prepare()
            c.play()
            return
        }
        val partIndex = c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex)
        scope.launch {
            val result = c.sendCustomCommand(
                SessionCommand(RemotePlaybackCommands.PLAY_SOURCE, Bundle.EMPTY),
                RemotePlaybackCommands.fromBook(
                    book = book,
                    partIndex = partIndex,
                    partOffsetMs = c.currentPosition.coerceAtLeast(0L),
                    speed = c.playbackParameters.speed,
                    startPlaying = true,
                ),
            ).await()
            if (result.resultCode != SessionResult.RESULT_SUCCESS) updateState()
        }
    }

    fun seekToPart(index: Int, offsetMs: Long = 0L) {
        val book = _currentBook.value ?: return
        controller?.seekTo(index.coerceIn(0, book.parts.lastIndex), offsetMs.coerceAtLeast(0L))
    }

    fun seekTo(wholeBookPositionMs: Long) {
        val book = _currentBook.value ?: return
        val c = controller ?: return
        c.seekTo(book.partIndexForPosition(wholeBookPositionMs), book.offsetInPart(wholeBookPositionMs))
    }

    fun skip(deltaMs: Long) {
        val book = _currentBook.value ?: return
        if (book.totalDurationMs == BookMath.UNKNOWN_DURATION_MS) {
            val c = controller ?: return
            c.seekTo((c.currentPosition + deltaMs).coerceAtLeast(0L))
            return
        }
        val total = book.totalDurationMs
        val ceiling = if (total == BookMath.UNKNOWN_DURATION_MS) Long.MAX_VALUE else total
        seekTo((currentWholeBookPosition() + deltaMs).coerceIn(0L, ceiling))
    }

    fun setSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    fun currentWholeBookPosition(): Long {
        val book = _currentBook.value ?: return 0L
        val c = controller ?: return 0L
        val partIndex = c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex)
        return book.wholeBookPosition(partIndex, c.currentPosition.coerceAtLeast(0L))
    }

    fun currentBookId(): String? = _currentBook.value?.id

    private fun updateState() {
        val c = controller
        val book = _currentBook.value
        val newState = if (c == null || book == null || c.mediaItemCount == 0) {
            PlaybackState.Idle
        } else {
            val partIndex = c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex)
            val partOffset = c.currentPosition.coerceAtLeast(0L)
            val wholePosition = book.wholeBookPosition(partIndex, partOffset)
            PlaybackState(
                isActive = true,
                isPlaying = c.isPlaying,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                wholeBookPositionMs = wholePosition,
                wholeBookDurationMs = book.totalDurationMs,
                currentPartIndex = partIndex,
                currentPartPositionMs = partOffset,
                currentChapterIndex = currentChapterIndex(book, wholePosition),
                playbackSpeed = c.playbackParameters.speed,
                hasError = c.playerError != null,
                errorMessage = c.playerError?.let { "Playback failed. Check file access and retry." },
            )
        }
        _state.value = newState
    }

    private fun currentChapterIndex(book: Book, wholePositionMs: Long): Int? {
        if (book.chapters.isEmpty()) return null
        val index = book.chapters.indexOfLast { it.startMs <= wholePositionMs }
        return index.takeIf { it >= 0 }
    }
}
