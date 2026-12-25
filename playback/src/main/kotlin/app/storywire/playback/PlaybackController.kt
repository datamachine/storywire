package app.storywire.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import app.storywire.model.Book
import app.storywire.model.BookMath
import app.storywire.model.records.Bookmark
import app.storywire.model.records.SavedPosition
import java.io.IOException
import java.util.LinkedHashSet
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A completed navigation snapshot consumed by the player feedback surface. */
data class PlaybackNavigationEvent(
    val bookId: String,
    val cause: String,
    val wholeBookPositionMs: Long,
    val partIndex: Int,
    val partPositionMs: Long,
    val eventId: String,
    val wasPlaying: Boolean = false,
    val recordBookId: String? = null,
    val contextRewindMs: Long? = null,
)

internal data class PlaybackLoadRequest(
    val bookId: String,
    val operationId: String,
    val partIndex: Int,
    val partPositionMs: Long,
    val speed: Float,
    val startPlaying: Boolean,
)

internal data class PlaybackLoadResponse(
    val operationId: String,
    val destination: RecordingNavigationDestination?,
)

internal fun interface PlaybackLoadCommand {
    suspend operator fun invoke(request: PlaybackLoadRequest): Result<PlaybackLoadResponse>
}

/** Filters service-originated bridge deliveries before handing them to the controller flow. */
internal class PlaybackNavigationEventBridge(
    private val deliver: (PlaybackNavigationEvent) -> Unit,
) {
    fun receive(event: PlaybackNavigationEvent) {
        if (event.cause.startsWith("external_") || event.cause == "context_rewind") deliver(event)
    }
}

/** Publishes each completed navigation operation at most once across app and bridge paths. */
internal class PlaybackNavigationEventPublisher(
    private val deliver: (PlaybackNavigationEvent) -> Unit,
) {
    private val eventIds = LinkedHashSet<String>()

    fun publish(event: PlaybackNavigationEvent) {
        if (!isEligibleNavigationCause(event.cause)) return
        synchronized(eventIds) {
            if (!eventIds.add(event.eventId)) return
            while (eventIds.size > 64) eventIds.remove(eventIds.first())
        }
        deliver(event)
    }
}

/** UI client for the service-owned player and recording command boundary. */
@UnstableApi
class PlaybackController private constructor(
    private val appContext: Context?,
    private val scope: CoroutineScope,
    private val loadBookCommand: PlaybackLoadCommand?,
) {

    constructor(context: Context, scope: CoroutineScope) : this(
        context.applicationContext,
        scope,
        null,
    )

    internal constructor(scope: CoroutineScope, loadBookCommand: PlaybackLoadCommand) : this(
        null,
        scope,
        loadBookCommand,
    )

    private val recordDependencies = appContext as? PlaybackRecordDependencies
    var onBookEnded: (String) -> Unit = {}

    fun endedWithPlayIntent(id: String): Boolean = currentBookId() == id &&
        controller?.playbackState == Player.STATE_ENDED && controller?.playWhenReady == true

    private var controller: MediaController? = null
    private val connectionMutex = Mutex()
    private var pollingJob: Job? = null
    private var bookResolutionJob: Job? = null
    private var resolvingBookId: String? = null
    private val _currentBook = MutableStateFlow<Book?>(null)
    val currentBook: StateFlow<Book?> = _currentBook.asStateFlow()

    private val _state = MutableStateFlow(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /** Completed, user-attributable navigation for transient player feedback. */
    private val _navigationEvents = MutableSharedFlow<PlaybackNavigationEvent>(extraBufferCapacity = 16)
    val navigationEvents: SharedFlow<PlaybackNavigationEvent> = _navigationEvents.asSharedFlow()
    private val navigationEventPublisher = PlaybackNavigationEventPublisher { event ->
        _navigationEvents.tryEmit(event)
    }
    private val navigationEventBridge = PlaybackNavigationEventBridge { event ->
        navigationEventPublisher.publish(event)
    }

    suspend fun connect() = connectionMutex.withLock {
        if (controller != null) return@withLock
        val context = requireNotNull(appContext) { "Playback context is unavailable" }
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val connected = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onCustomCommand(
                    controller: MediaController,
                    command: SessionCommand,
                    args: android.os.Bundle,
                ): ListenableFuture<SessionResult> {
                    if (command.customAction == RecordingCommands.NAVIGATION_COMPLETED) {
                        runCatching { RecordingCommands.navigationCompleted(args) }
                            .onSuccess(navigationEventBridge::receive)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .buildAsync().await()
        controller = connected
        connected.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = updateState()
            override fun onPlaybackStateChanged(playbackState: Int) {
                updateState()
                if (playbackState == Player.STATE_ENDED) {
                    currentBookId()?.takeIf(::endedWithPlayIntent)?.let(onBookEnded)
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) = updateState()
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = updateState()
            override fun onPlayerError(error: PlaybackException) = updateState()
            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) = updateState()
        })
        synchronizeBookFromServiceState()
        updateState()
        pollingJob = scope.launch {
            while (true) {
                delay(500L)
                updateState()
            }
        }
    }

    fun release() {
        pollingJob?.cancel()
        pollingJob = null
        bookResolutionJob?.cancel()
        bookResolutionJob = null
        resolvingBookId = null
        controller?.release()
        controller = null
        _currentBook.value = null
        _state.value = PlaybackState.Idle
    }

    /** Loads a local or remote book through the service and applies a non-recorded initial resume. */
    suspend fun play(
        book: Book,
        startPositionMs: Long = 0L,
        startPlaying: Boolean = true,
        resumePartIndex: Int? = null,
        resumePartPositionMs: Long? = null,
        speed: Float = 1f,
        navigationCause: String? = null,
    ): Result<Unit> {
        val c = controller
        if (c == null && loadBookCommand == null) {
            return Result.failure(IllegalStateException("Playback is not connected"))
        }
        if (book.parts.isEmpty()) return Result.failure(IllegalArgumentException("Book has no playable parts"))
        val partIndex = resumePartIndex?.coerceIn(0, book.parts.lastIndex)
            ?: book.partIndexForPosition(startPositionMs)
        val offset = resumePartPositionMs?.coerceAtLeast(0L)
            ?: book.offsetInPart(startPositionMs)
        val operationId = UUID.randomUUID().toString()
        val response = loadBookCommand?.invoke(
            PlaybackLoadRequest(
                bookId = book.id,
                operationId = operationId,
                partIndex = partIndex,
                partPositionMs = offset,
                speed = speed,
                startPlaying = startPlaying,
            ),
        ) ?: send(
            requireNotNull(c),
            RecordingCommands.LOAD_BOOK,
            RecordingCommands.loadBook(
                catalogBookId = book.id,
                operationId = operationId,
                partIndex = partIndex,
                partOffsetMs = offset,
                speed = speed,
                startPlaying = startPlaying,
            ),
        ).map { result ->
            PlaybackLoadResponse(
                operationId = runCatching { RecordingCommands.operationId(result.extras) }
                    .getOrDefault(operationId),
                destination = RecordingCommands.navigationDestination(result.extras),
            )
        }
        return response.map { loadResponse ->
            _currentBook.value = book
            updateState()
            navigationCause?.let { cause ->
                if (isEligibleNavigationCause(cause)) {
                    navigationEventFromDestination(
                        cause = cause,
                        eventId = loadResponse.operationId,
                        destination = loadResponse.destination,
                    )?.let(::emitNavigation)
                }
            }
        }
    }

    fun playPause() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun pause() = controller?.pause()

    fun play() = controller?.play()

    suspend fun stopAndFlush(expectedCatalogBookId: String? = null): Boolean {
        if (controller == null) connect()
        val c = requireNotNull(controller) { "Playback is not connected" }
        val result = send(
            c,
            RecordingCommands.STOP_AND_FLUSH,
            RecordingCommands.stopAndFlush(UUID.randomUUID().toString(), expectedCatalogBookId),
        ).getOrThrow()
        val applied = RecordingCommands.stopApplied(result.extras)
        if (applied) clearClientState()
        return applied
    }

    fun retry() {
        val c = controller ?: return
        val book = _currentBook.value ?: return
        val partIndex = c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex)
        val partPosition = c.currentPosition.coerceAtLeast(0L)
        val speed = c.playbackParameters.speed
        scope.launch {
            play(
                book = book,
                startPlaying = true,
                resumePartIndex = partIndex,
                resumePartPositionMs = partPosition,
                speed = speed,
            )
        }
    }

    fun seekToPart(index: Int, offsetMs: Long = 0L, cause: String = "part") {
        val book = _currentBook.value ?: return
        enqueueSeek(index.coerceIn(0, book.parts.lastIndex), offsetMs.coerceAtLeast(0L), cause)
    }

    fun seekTo(wholeBookPositionMs: Long, cause: String = "scrub") {
        val book = _currentBook.value ?: return
        enqueueSeek(
            book.partIndexForPosition(wholeBookPositionMs),
            book.offsetInPart(wholeBookPositionMs),
            cause,
        )
    }

    /** Moves the loaded book to [wholeBookPositionMs] while keeping playback paused. */
    suspend fun moveToPositionPaused(
        wholeBookPositionMs: Long,
        cause: String,
        automatic: Boolean,
        expectedUpdatedAtMs: Long?,
    ): Result<Unit> {
        val c = controller ?: return Result.failure(IllegalStateException("Playback is not connected"))
        val book = _currentBook.value ?: return Result.failure(IllegalStateException("No book is loaded"))
        if (book.totalDurationMs <= 0L || book.totalDurationMs == BookMath.UNKNOWN_DURATION_MS) {
            return Result.failure(IllegalStateException("Book duration is unknown"))
        }
        val partIndex = book.partIndexForPosition(wholeBookPositionMs)
        val offset = book.offsetInPart(wholeBookPositionMs)
        if (!automatic) c.pause()
        return send(
            c,
            RecordingCommands.SEEK,
            RecordingCommands.seek(
                operationId = UUID.randomUUID().toString(),
                partIndex = partIndex,
                partOffsetMs = offset.coerceAtLeast(0L),
                cause = cause,
                expectedBookId = book.id,
                automatic = automatic,
                expectedUpdatedAtMs = expectedUpdatedAtMs,
            ),
        ).map {
            updateState()
        }
    }

    fun skip(deltaMs: Long) {
        val book = _currentBook.value ?: return
        if (book.totalDurationMs == BookMath.UNKNOWN_DURATION_MS) {
            val c = controller ?: return
            enqueueSeek(
                c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex),
                (c.currentPosition + deltaMs).coerceAtLeast(0L),
                "skip",
            )
            return
        }
        seekTo(
            (currentWholeBookPosition() + deltaMs).coerceIn(0L, book.totalDurationMs),
            cause = "skip",
        )
    }

    fun setSpeed(speed: Float) {
        controller?.setPlaybackSpeed(speed)
    }

    suspend fun captureBookmark(operationId: String): Bookmark {
        require(operationId.isNotBlank()) { "Bookmark operation ID must not be blank" }
        if (controller == null) connect()
        val c = controller ?: throw IllegalStateException("Playback is not connected")
        val book = _currentBook.value ?: throw IllegalStateException("No book is loaded")
        val records = recordDependencies?.recordsRepository()
            ?: throw IllegalStateException("Record storage is unavailable")
        val recordBook = records.attach(book)
        val response = send(
            c,
            RecordingCommands.CAPTURE_BOOKMARK,
            RecordingCommands.captureBookmark(operationId),
        ).getOrThrow()
        val bookmarkId = RecordingCommands.bookmarkId(response.extras)
        return records.bookmarks(recordBook.id).first { bookmarks ->
            bookmarks.any { it.id == bookmarkId }
        }.first { it.id == bookmarkId }
    }

    suspend fun restore(position: SavedPosition): Result<Unit> {
        if (controller == null) connect()
        val c = controller ?: return Result.failure(IllegalStateException("Playback is not connected"))
        return send(
            c,
            RecordingCommands.RESTORE,
            RecordingCommands.restore(UUID.randomUUID().toString(), position),
        ).fold(
            onSuccess = { response ->
                updateState()
                emitNavigationIfEligible(
                    cause = "bookmark",
                    response = response,
                    fallbackBookId = _currentBook.value?.id,
                )
                Result.success(Unit)
            },
            onFailure = { Result.failure(it) },
        )
    }

    /** Requests the service-owned immediate Undo target, if one is still live. */
    suspend fun undo(): Result<Unit> {
        if (controller == null) connect()
        val c = controller ?: return Result.failure(IllegalStateException("Playback is not connected"))
        return send(
            c,
            RecordingCommands.UNDO,
            RecordingCommands.operation(UUID.randomUUID().toString()),
        ).fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { Result.failure(it) },
        )
    }

    suspend fun clearHistory(recordBookId: String): Result<Unit> {
        if (controller == null) connect()
        val c = controller ?: return Result.failure(IllegalStateException("Playback is not connected"))
        return send(
            c,
            RecordingCommands.CLEAR_HISTORY,
            RecordingCommands.clearHistory(recordBookId),
        ).fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { Result.failure(it) },
        )
    }

    fun currentWholeBookPosition(): Long {
        val book = _currentBook.value ?: return 0L
        val c = controller ?: return 0L
        val partIndex = c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex)
        return book.wholeBookPosition(partIndex, c.currentPosition.coerceAtLeast(0L))
    }

    fun snapshot(bookId: String): PlaybackState? {
        if (currentBookId() != bookId) return null
        updateState()
        return state.value.takeIf { it.isActive }
    }

    fun currentBookId(): String? = controller?.currentMediaItem?.let(MediaItems::catalogBookId)

    private fun enqueueSeek(partIndex: Int, partOffsetMs: Long, cause: String) {
        val c = controller ?: return
        scope.launch {
            val operationId = UUID.randomUUID().toString()
            send(
                c,
                RecordingCommands.SEEK,
                RecordingCommands.seek(
                    operationId = operationId,
                    partIndex = partIndex,
                    partOffsetMs = partOffsetMs,
                    cause = cause,
                ),
            ).onSuccess { response ->
                updateState()
                emitNavigationIfEligible(cause, response, fallbackEventId = operationId)
            }
        }
    }

    private fun emitNavigationIfEligible(
        cause: String,
        response: SessionResult,
        fallbackBookId: String? = _currentBook.value?.id,
        fallbackState: PlaybackState = _state.value,
        fallbackEventId: String = UUID.randomUUID().toString(),
    ) {
        if (!isEligibleNavigationCause(cause)) return
        navigationEventFromResponse(
            cause = cause,
            response = response,
            fallbackBookId = fallbackBookId,
            fallbackState = fallbackState,
            fallbackEventId = fallbackEventId,
        )?.let(::emitNavigation)
    }

    private fun emitNavigation(event: PlaybackNavigationEvent) {
        navigationEventPublisher.publish(event)
    }

    private suspend fun send(
        controller: MediaController,
        action: String,
        args: android.os.Bundle,
    ): Result<SessionResult> = try {
        val response = controller.sendCustomCommand(SessionCommand(action, android.os.Bundle.EMPTY), args).await()
        if (response.resultCode == SessionResult.RESULT_SUCCESS) {
            Result.success(response)
        } else {
            Result.failure(playbackCommandFailure(action, response.resultCode))
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun updateState() {
        val c = controller
        if (c == null) {
            if (loadBookCommand != null) return
            clearClientState()
            return
        }
        if (c.mediaItemCount == 0) {
            clearClientState()
            return
        }
        val serviceBookId = c.currentMediaItem?.let(MediaItems::catalogBookId)
        var book = _currentBook.value?.takeIf { it.id == serviceBookId }
        if (book == null && serviceBookId != null) {
            resolveBookFromServiceState(serviceBookId)
            book = _currentBook.value?.takeIf { it.id == serviceBookId }
        }
        if (book == null) {
            _state.value = PlaybackState.Idle
            return
        }
        val partIndex = c.currentMediaItemIndex.coerceIn(0, book.parts.lastIndex)
        val partOffset = c.currentPosition.coerceAtLeast(0L)
        val wholePosition = book.wholeBookPosition(partIndex, partOffset)
        _state.value = PlaybackState(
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

    private fun resolveBookFromServiceState(catalogBookId: String) {
        if (bookResolutionJob?.isActive == true && resolvingBookId == catalogBookId) return
        val dependencies = recordDependencies ?: return
        bookResolutionJob?.cancel()
        resolvingBookId = catalogBookId
        bookResolutionJob = scope.launch {
            try {
                val resolved = dependencies.recordingBook(catalogBookId)
                val activeId = controller?.currentMediaItem?.let(MediaItems::catalogBookId)
                if (resolved != null && activeId == catalogBookId) {
                    _currentBook.value = resolved
                    updateState()
                }
            } finally {
                if (resolvingBookId == catalogBookId) resolvingBookId = null
            }
        }
    }

    private suspend fun synchronizeBookFromServiceState() {
        val c = controller ?: return
        val catalogBookId = c.currentMediaItem?.let(MediaItems::catalogBookId) ?: return
        val resolved = recordDependencies?.recordingBook(catalogBookId) ?: return
        if (c.currentMediaItem?.let(MediaItems::catalogBookId) == catalogBookId) {
            _currentBook.value = resolved
        }
    }

    private fun clearClientState() {
        bookResolutionJob?.cancel()
        bookResolutionJob = null
        resolvingBookId = null
        _currentBook.value = null
        _state.value = PlaybackState.Idle
    }

    fun applyEmbeddedChapters(book: Book, chapters: List<app.storywire.model.Chapter>) {
        val active = _currentBook.value ?: return
        if (active.id != book.id || active.parts != book.parts || active.chapters.isNotEmpty()) return
        _currentBook.value = active.copy(chapters = chapters)
        updateState()
    }

    private fun currentChapterIndex(book: Book, wholePositionMs: Long): Int? {
        if (book.chapters.isEmpty()) return null
        val index = book.chapters.indexOfLast { it.startMs <= wholePositionMs }
        return index.takeIf { it >= 0 }
    }
}

internal fun playbackCommandFailure(action: String, resultCode: Int): Throwable =
    if (action == RecordingCommands.UNDO && resultCode == SessionError.ERROR_NOT_SUPPORTED) {
        UndoUnavailableException()
    } else {
        IOException("Playback command failed ($resultCode)")
    }

private fun isEligibleNavigationCause(cause: String): Boolean =
    cause == "scrub" || cause == "skip" || cause == "chapter" || cause == "part" ||
        cause == "sleep_recovery" || cause == "bookmark" || cause == "context_rewind" || cause.startsWith("external_")

internal fun navigationEventFromResponse(
    cause: String,
    response: SessionResult,
    fallbackBookId: String?,
    fallbackState: PlaybackState,
    fallbackEventId: String,
): PlaybackNavigationEvent? {
    if (response.resultCode != SessionResult.RESULT_SUCCESS) return null
    val destination = RecordingCommands.navigationDestination(response.extras)
    if (destination != null) {
        return navigationEventFromDestination(
            cause = cause,
            eventId = runCatching { RecordingCommands.operationId(response.extras) }
                .getOrDefault(fallbackEventId),
            destination = destination,
        )
    }
    if (!fallbackState.isActive || fallbackBookId == null) return null
    return PlaybackNavigationEvent(
        bookId = fallbackBookId,
        cause = cause,
        wholeBookPositionMs = fallbackState.wholeBookPositionMs,
        partIndex = fallbackState.currentPartIndex,
        partPositionMs = fallbackState.currentPartPositionMs,
        eventId = runCatching { RecordingCommands.operationId(response.extras) }
            .getOrDefault(fallbackEventId),
        wasPlaying = fallbackState.isPlaying,
    )
}

internal fun navigationEventFromDestination(
    cause: String,
    eventId: String,
    destination: RecordingNavigationDestination?,
): PlaybackNavigationEvent? = destination?.let {
    PlaybackNavigationEvent(
        bookId = it.catalogBookId,
        recordBookId = it.recordBookId,
        cause = cause,
        wholeBookPositionMs = it.wholeBookPositionMs,
        partIndex = it.partIndex,
        partPositionMs = it.partPositionMs,
        eventId = eventId,
        wasPlaying = it.wasPlaying,
    )
}
