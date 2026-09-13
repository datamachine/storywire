package com.omnitome.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.omnitome.model.Book
import com.omnitome.model.BookMath
import com.omnitome.model.records.Bookmark
import com.omnitome.model.records.LayoutPart
import com.omnitome.model.records.MediaLayout
import com.omnitome.model.records.PositionResolution
import com.omnitome.model.records.PositionResolver
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/** Owns playable media, recording order, and authenticated source sessions. */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var recordingPlayer: RecordingPlayer? = null
    @Volatile
    private var remoteResolver: RemotePlaybackResolver? = null
    @Volatile
    private var remoteSessionId: String? = null
    @Volatile
    private var remoteCatalogBookId: String? = null
    @Volatile
    private var remoteRecoveryUsed = false
    @Volatile
    private var recoveringRemotePlayback = false
    @Volatile
    private var stoppingPlayback = false
    /** Serializes source negotiation, playlist replacement, recovery, and stop transitions. */
    private val transitionGuard = PlaybackTransitionGuard()
    private lateinit var dependencies: PlaybackServiceDependencies
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recordingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bookmarkResults = object : LinkedHashMap<String, Bookmark>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bookmark>?): Boolean = size > 32
    }

    override fun onCreate() {
        super.onCreate()
        dependencies = application as? PlaybackServiceDependencies
            ?: error("Application must provide playback dependencies")
        remoteResolver = dependencies.remotePlaybackResolver()

        val dataSourceFactory = DefaultDataSource.Factory(this, DynamicRemoteDataSourceFactory { remoteResolver })
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory))
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exoPlayer = player

        val coordinator = RecordingCoordinator(
            repository = dependencies.recordsRepository(),
            scope = recordingScope,
        )
        val recording = RecordingPlayer(
            delegate = player,
            coordinator = coordinator,
            scope = recordingScope,
            onExternalStop = ::requestExternalStop,
            onNavigationCompleted = ::broadcastNavigationCompleted,
            contextRewindEnabled = { dependencies.contextRewindEnabled() },
        )
        recordingPlayer = recording

        val sessionBuilder = MediaSession.Builder(this, recording)
            .setCallback(SessionCallback())
        launchPendingIntent()?.let(sessionBuilder::setSessionActivity)
        mediaSession = sessionBuilder.build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_IDLE &&
                    player.playerError == null &&
                    remoteSessionId != null &&
                    !recoveringRemotePlayback &&
                    !stoppingPlayback
                ) {
                    closeRemoteSession()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (remoteSessionId != null && !remoteRecoveryUsed && !recoveringRemotePlayback) {
                    recoverRemotePlayback()
                }
            }
        })

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("playback")
                .setChannelName(R.string.playback_channel_name)
                .setNotificationId(1001)
                .build(),
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    /** Relays service-owned external navigation completion to the app's MediaController. */
    private fun broadcastNavigationCompleted(event: PlaybackNavigationEvent) {
        mediaSession?.broadcastCustomCommand(
            SessionCommand(RecordingCommands.NAVIGATION_COMPLETED, Bundle.EMPTY),
            RecordingCommands.navigationCompleted(event),
        )
    }

    override fun onDestroy() {
        if (::dependencies.isInitialized) dependencies.onPlaybackStopped()
        // Invalidate queued transitions before waiting for the boundary. A transition that is
        // already in flight may finish, but it cannot start a new player operation after this
        // point; teardown owns the next boundary entry.
        transitionGuard.beginTeardown()
        // onDestroy runs on the player's application looper. Capture synchronously while that
        // looper is available, then flush using the immutable value so teardown never waits for
        // a snapshot posted back to this blocked looper.
        val recording = recordingPlayer
        val finalSnapshot = recording?.captureSnapshot()
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_DRAIN_MS) {
                transitionGuard.withTeardown {
                    stoppingPlayback = true
                    try {
                        try {
                            recording?.stopAndFlush(finalSnapshot, clearPlayer = false)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Teardown is best effort; periodic writes are the primary durability path.
                        }
                        try {
                            closeRemoteSessionAndWait()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Session expiry also handles a remote close that cannot finish here.
                        }
                    } finally {
                        stoppingPlayback = false
                    }
                }
            }
        }
        recording?.stopAndClearNow()
        recording?.close()
        recordingPlayer = null
        mediaSession?.release()
        mediaSession = null
        exoPlayer?.release()
        exoPlayer = null
        serviceScope.cancel()
        recordingScope.cancel()
        super.onDestroy()
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val defaults = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build()
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            builder.setAvailablePlayerCommands(
                PlaybackCommandPolicy.withoutPlaylistMutation(defaults.availablePlayerCommands),
            )
            if (controller.packageName == packageName) {
                builder.setAvailableSessionCommands(
                    defaults.availableSessionCommands.buildUpon()
                        .addSessionCommands(RecordingCommands.commands)
                        .build(),
                )
            }
            return builder.build()
        }

        @Suppress("DEPRECATION")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int = if (PlaybackCommandPolicy.isPlaylistMutation(playerCommand)) {
            SessionError.ERROR_PERMISSION_DENIED
        } else {
            SessionResult.RESULT_SUCCESS
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (controller.packageName != packageName) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            if (RecordingCommands.commands.none { it.customAction == customCommand.customAction }) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            val result = SettableFuture.create<SessionResult>()
            serviceScope.launch {
                val response = try {
                    handleRecordingCommand(customCommand.customAction, args)
                } catch (cancelled: CancellationException) {
                    result.cancel(false)
                    throw cancelled
                } catch (_: IllegalArgumentException) {
                    SessionResult(SessionError.ERROR_BAD_VALUE)
                } catch (_: Exception) {
                    SessionResult(SessionError.ERROR_IO)
                }
                if (!result.isDone) result.set(response)
            }
            return result
        }
    }

    private suspend fun handleRecordingCommand(action: String, args: Bundle): SessionResult {
        val recording = requireNotNull(recordingPlayer)
        return when (action) {
            RecordingCommands.LOAD_BOOK -> {
                val operationId = RecordingCommands.operationId(args)
                val catalogBookId = RecordingCommands.catalogBookId(args)
                val book = dependencies.recordingBook(catalogBookId)
                    ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                val destination = withContext(Dispatchers.IO) {
                    transitionGuard.withTransition {
                        loadBook(
                            recording = recording,
                            book = book,
                            partIndex = RecordingCommands.partIndex(args),
                            partOffsetMs = RecordingCommands.partOffsetMs(args),
                            speed = RecordingCommands.speed(args),
                            startPlaying = RecordingCommands.startPlaying(args),
                        )
                    }
                }
                SessionResult(
                    SessionResult.RESULT_SUCCESS,
                    RecordingCommands.success(operationId, navigation = destination),
                )
            }
            RecordingCommands.SEEK -> {
                val operationId = RecordingCommands.operationId(args)
                val seek = RecordingSeekRequest.absolute(
                    operationId = operationId,
                    mediaItemIndex = RecordingCommands.partIndex(args),
                    positionMs = RecordingCommands.partOffsetMs(args),
                    cause = RecordingCommands.cause(args),
                )
                val event = recording.recordedSeek(seek).getOrElse {
                    return SessionResult(SessionError.ERROR_IO)
                }
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(event.id))
            }
            RecordingCommands.CAPTURE_BOOKMARK -> {
                val operationId = RecordingCommands.operationId(args)
                val bookmark = bookmarkResults[operationId] ?: run {
                    val position = recording.currentPosition()
                        ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                    val records = dependencies.recordsRepository()
                    val persisted = records.bookmarks(position.recordBookId)
                        .first()
                        .firstOrNull { it.id == operationId }
                    persisted ?: run {
                        val now = System.currentTimeMillis()
                        records.putBookmark(
                            Bookmark(
                                operationId,
                                position,
                                title = null,
                                note = null,
                                createdAtMs = now,
                                updatedAtMs = now,
                            ),
                        )
                    }
                }.also { bookmarkResults[operationId] = it }
                SessionResult(
                    SessionResult.RESULT_SUCCESS,
                    RecordingCommands.success(operationId, bookmark.id),
                )
            }
            RecordingCommands.RESTORE -> {
                val operationId = RecordingCommands.operationId(args)
                val position = RecordingCommands.savedPosition(args)
                val book = recording.currentBook()
                    ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                val current = recording.currentPosition()
                    ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)
                if (position.recordBookId != current.recordBookId ||
                    position.layoutRevision != current.layoutRevision
                ) {
                    return SessionResult(SessionError.ERROR_BAD_VALUE)
                }
                val layout = MediaLayout.fromParts(
                    book.parts.map {
                        LayoutPart(
                            it.id,
                            it.durationMs.takeUnless { duration -> duration == BookMath.UNKNOWN_DURATION_MS },
                        )
                    },
                )
                val resolved = PositionResolver.resolve(position, layout)
                if (resolved !is PositionResolution.Resolved) {
                    return SessionResult(SessionError.ERROR_BAD_VALUE)
                }
                recording.recordedSeek(
                    RecordingSeekRequest.absolute(
                        operationId = operationId,
                        mediaItemIndex = resolved.partIndex,
                        positionMs = resolved.offsetMs,
                        cause = "restore",
                        recovery = true,
                    ),
                ).getOrElse { return SessionResult(SessionError.ERROR_IO) }
                recording.pause()
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
            }
            RecordingCommands.STOP_AND_FLUSH -> {
                val operationId = RecordingCommands.operationId(args)
                withContext(Dispatchers.IO) {
                    transitionGuard.withTransition { stopPlaybackAndFlush(recording) }
                }
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
            }
            RecordingCommands.CLEAR_HISTORY -> {
                recording.clearHistory(RecordingCommands.recordBookId(args))
                SessionResult(SessionResult.RESULT_SUCCESS)
            }
            RecordingCommands.UNDO -> {
                val operationId = RecordingCommands.operationId(args)
                val result = withContext(Dispatchers.IO) {
                    transitionGuard.withTransition { recording.undo(operationId) }
                }
                val code = undoSessionResultCode(result)
                if (code == SessionResult.RESULT_SUCCESS) {
                    SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
                } else {
                    SessionResult(code)
                }
            }
            else -> SessionResult(SessionError.ERROR_NOT_SUPPORTED)
        }
    }

    private suspend fun loadBook(
        recording: RecordingPlayer,
        book: Book,
        partIndex: Int,
        partOffsetMs: Long,
        speed: Float,
        startPlaying: Boolean,
    ): RecordingNavigationDestination {
        transitionGuard.checkActive()
        require(book.parts.isNotEmpty()) { "Book has no playable parts" }
        val index = partIndex.coerceIn(0, book.parts.lastIndex)
        val sourceRef = book.sourceRef
        val localParts = dependencies.offlinePlaybackResolver()?.localParts(book)
        val prepared = when {
            localParts != null -> PreparedPlaylist(MediaItems.forLocalBook(book, localParts), null, null)
            sourceRef == null -> PreparedPlaylist(MediaItems.forBook(book), null, null)
            else -> {
                val resolver = dependencies.remotePlaybackResolver()
                    ?: error("Remote playback is not configured")
                val resolved = resolver.openBook(sourceRef)
                require(resolved.book == sourceRef) { "Remote playback returned a different book" }
                require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
                PreparedPlaylist(
                    items = MediaItems.forResolvedSession(book, resolved),
                    resolver = resolver,
                    session = resolved,
                )
            }
        }

        // Resolve and build all new media before touching the outgoing recording or session.
        // RecordingPlayer.replaceBook holds its own operation lock while it samples/flushes the
        // outgoing position, attaches the new identity, and installs this prepared playlist.
        val oldSessionId = remoteSessionId
        val oldResolver = remoteResolver
        val loadResult = try {
            transitionGuard.checkActive()
            val result = recording.replaceBook(
                book = book,
                mediaItems = prepared.items,
                startIndex = index,
                startPositionMs = partOffsetMs,
                speed = speed,
                startPlaying = startPlaying,
            )
            transitionGuard.checkActive()
            result
        } catch (failure: Throwable) {
            // The old source is still active here. Dispose only the newly opened session so a
            // failed player/coordinator transition does not leak it or disturb the old state.
            prepared.session?.let { runCatching { prepared.resolver?.closeSession(it.id) } }
            throw failure
        }

        if (oldSessionId != null && oldSessionId != prepared.session?.id) {
            runCatching { oldResolver?.closeSession(oldSessionId) }
        }
        remoteResolver = prepared.resolver
        remoteSessionId = prepared.session?.id
        remoteCatalogBookId = prepared.session?.let { book.id }
        remoteRecoveryUsed = false
        val destination = loadResult.destination
        return RecordingNavigationDestination(
            catalogBookId = book.id,
            recordBookId = loadResult.recordBook.id,
            partIndex = destination.mediaItemIndex,
            partPositionMs = destination.offsetMs,
            wholeBookPositionMs = book.wholeBookPosition(
                destination.mediaItemIndex.coerceIn(0, book.parts.lastIndex),
                destination.offsetMs,
            ),
            wasPlaying = loadResult.wasPlaying,
        )
    }

    /** Reopens an expired source session once, preserving transport, speed, part, and offset. */
    private fun recoverRemotePlayback() {
        val expectedCatalogBookId = remoteCatalogBookId ?: return
        val expectedSessionId = remoteSessionId
        val player = exoPlayer ?: return
        val recording = recordingPlayer ?: return
        // The listener is invoked on the player's application looper, so capture these values
        // before moving the transition body off that looper for teardown-safe cancellation.
        val partIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        val partOffsetMs = player.currentPosition.coerceAtLeast(0L)
        val speed = player.playbackParameters.speed
        val startPlaying = player.playWhenReady
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                transitionGuard.withTransitionIfActive {
                    if (remoteCatalogBookId != expectedCatalogBookId ||
                        remoteSessionId != expectedSessionId ||
                        remoteRecoveryUsed
                    ) return@withTransitionIfActive
                    val resolver = remoteResolver ?: return@withTransitionIfActive
                    remoteRecoveryUsed = true
                    recoveringRemotePlayback = true
                    var openedSessionId: String? = null
                    try {
                        transitionGuard.checkActive()
                        val book = dependencies.recordingBook(expectedCatalogBookId)
                            ?: error("Remote book is no longer in the catalog")
                        val resolved = resolver.openBook(requireNotNull(book.sourceRef))
                        require(resolved.book == book.sourceRef) { "Remote playback returned a different book" }
                        require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
                        openedSessionId = resolved.id
                        transitionGuard.checkActive()
                        recording.replacePlaylist(
                            MediaItems.forResolvedSession(book, resolved),
                            partIndex.coerceIn(0, resolved.parts.lastIndex),
                            partOffsetMs,
                            speed,
                            startPlaying,
                        )
                        transitionGuard.checkActive()
                        val oldSessionId = remoteSessionId
                        remoteSessionId = resolved.id
                        if (oldSessionId != null && oldSessionId != resolved.id) {
                            runCatching { resolver.closeSession(oldSessionId) }
                        }
                        openedSessionId = null
                    } catch (_: Exception) {
                        openedSessionId?.let { id ->
                            if (id != remoteSessionId) runCatching { resolver.closeSession(id) }
                        }
                        // Keep the current identity and playlist in place; pause so the caller can
                        // retry recovery without ever installing a mismatched source.
                        if (!transitionGuard.isTeardownStarted()) {
                            Handler(player.applicationLooper).post {
                                if (!transitionGuard.isTeardownStarted()) player.playWhenReady = false
                            }
                        }
                    } finally {
                        recoveringRemotePlayback = false
                    }
                }
            }
        }
    }

    private fun closeRemoteSession() {
        val expected = remoteSessionId?.let {
            RemoteSessionIdentity(remoteResolver, it, remoteCatalogBookId)
        } ?: return
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                transitionGuard.withTransitionIfActive { closeRemoteSessionAndWait(expected) }
            }
        }
    }

    private suspend fun stopPlaybackAndFlush(recording: RecordingPlayer) {
        dependencies.onPlaybackStopped()
        stoppingPlayback = true
        try {
            recording.stopAndFlush()
            closeRemoteSessionAndWait()
            remoteCatalogBookId = null
        } finally {
            stoppingPlayback = false
        }
    }

    private suspend fun closeRemoteSessionAndWait(expected: RemoteSessionIdentity? = null) {
        val id = remoteSessionId ?: return
        val resolver = remoteResolver
        val current = RemoteSessionIdentity(resolver, id, remoteCatalogBookId)
        val expectedIdentity = expected ?: current
        closeRemoteSessionIfCurrent(
            expected = expectedIdentity,
            current = {
                remoteSessionId?.let {
                    RemoteSessionIdentity(remoteResolver, it, remoteCatalogBookId)
                }
            },
            closeSession = { sessionId ->
                resolver?.let { runCatching { it.closeSession(sessionId) } }
            },
            clearCurrent = {
                remoteSessionId = null
                remoteCatalogBookId = null
            },
        )
    }

    private fun requestExternalStop() {
        serviceScope.launch {
            withContext(Dispatchers.IO) {
                transitionGuard.withTransitionIfActive {
                    val recording = recordingPlayer ?: run {
                        dependencies.onPlaybackStopped()
                        return@withTransitionIfActive
                    }
                    runCatching { stopPlaybackAndFlush(recording) }
                }
            }
        }
    }

    private data class PreparedPlaylist(
        val items: List<androidx.media3.common.MediaItem>,
        val resolver: RemotePlaybackResolver?,
        val session: ResolvedPlaybackSession?,
    )

    private fun launchPendingIntent(): PendingIntent? {
        val launchIntent: Intent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        const val SHUTDOWN_DRAIN_MS = 2_000L
    }
}

internal fun undoSessionResultCode(result: Result<*>): Int = result.fold(
    onSuccess = { SessionResult.RESULT_SUCCESS },
    onFailure = { error ->
        if (error is UndoUnavailableException) {
            SessionError.ERROR_NOT_SUPPORTED
        } else {
            SessionError.ERROR_IO
        }
    },
)
