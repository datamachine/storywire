package com.omnitome.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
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

/** Owns playable media, recording order, and authenticated source sessions. */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null
    private var recordingPlayer: RecordingPlayer? = null
    private var remoteResolver: RemotePlaybackResolver? = null
    private var remoteSessionId: String? = null
    private var remoteCatalogBookId: String? = null
    private var remoteRecoveryUsed = false
    private var recoveringRemotePlayback = false
    private var stoppingPlayback = false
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
        val recording = RecordingPlayer(player, coordinator, recordingScope)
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

    override fun onDestroy() {
        // onDestroy runs on the player's application looper. Capture synchronously while that
        // looper is available, then flush using the immutable value so teardown never waits for
        // a snapshot posted back to this blocked looper.
        val recording = recordingPlayer
        val finalSnapshot = recording?.captureSnapshot()
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_DRAIN_MS) {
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
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (controller.packageName == packageName) {
                val defaults = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build()
                builder.setAvailableSessionCommands(
                    defaults.availableSessionCommands.buildUpon()
                        .addSessionCommands(RecordingCommands.commands)
                        .build(),
                )
            }
            return builder.build()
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
                loadBook(
                    recording = recording,
                    book = book,
                    partIndex = RecordingCommands.partIndex(args),
                    partOffsetMs = RecordingCommands.partOffsetMs(args),
                    speed = RecordingCommands.speed(args),
                    startPlaying = RecordingCommands.startPlaying(args),
                )
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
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
                stoppingPlayback = true
                try {
                    recording.stopAndFlush()
                    closeRemoteSessionAndWait()
                    remoteCatalogBookId = null
                } finally {
                    stoppingPlayback = false
                }
                SessionResult(SessionResult.RESULT_SUCCESS, RecordingCommands.success(operationId))
            }
            RecordingCommands.CLEAR_HISTORY -> {
                recording.clearHistory(RecordingCommands.recordBookId(args))
                SessionResult(SessionResult.RESULT_SUCCESS)
            }
            RecordingCommands.UNDO -> SessionResult(SessionError.ERROR_NOT_SUPPORTED)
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
    ) {
        require(book.parts.isNotEmpty()) { "Book has no playable parts" }
        recording.load(book)
        val index = partIndex.coerceIn(0, book.parts.lastIndex)
        val sourceRef = book.sourceRef
        val items = if (sourceRef == null) {
            closeRemoteSessionAndWait()
            remoteCatalogBookId = null
            MediaItems.forBook(book)
        } else {
            remoteResolver = dependencies.remotePlaybackResolver()
            val resolver = remoteResolver ?: error("Remote playback is not configured")
            closeRemoteSessionAndWait()
            val resolved = resolver.openBook(sourceRef)
            require(resolved.book == sourceRef) { "Remote playback returned a different book" }
            require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
            remoteSessionId = resolved.id
            remoteCatalogBookId = book.id
            remoteRecoveryUsed = false
            MediaItems.forResolvedSession(book, resolved)
        }
        recording.replacePlaylist(items, index, partOffsetMs, speed, startPlaying)
    }

    /** Reopens an expired source session once, preserving transport, speed, part, and offset. */
    private fun recoverRemotePlayback() {
        val catalogBookId = remoteCatalogBookId ?: return
        val resolver = remoteResolver ?: return
        val player = exoPlayer ?: return
        val recording = recordingPlayer ?: return
        remoteRecoveryUsed = true
        recoveringRemotePlayback = true
        val partIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        val partOffsetMs = player.currentPosition.coerceAtLeast(0L)
        val speed = player.playbackParameters.speed
        val startPlaying = player.playWhenReady
        serviceScope.launch {
            try {
                val book = dependencies.recordingBook(catalogBookId)
                    ?: error("Remote book is no longer in the catalog")
                val oldSessionId = remoteSessionId
                remoteSessionId = null
                if (oldSessionId != null) runCatching { resolver.closeSession(oldSessionId) }
                val resolved = resolver.openBook(requireNotNull(book.sourceRef))
                require(resolved.book == book.sourceRef) { "Remote playback returned a different book" }
                require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
                remoteSessionId = resolved.id
                recording.replacePlaylist(
                    MediaItems.forResolvedSession(book, resolved),
                    partIndex.coerceIn(0, resolved.parts.lastIndex),
                    partOffsetMs,
                    speed,
                    startPlaying,
                )
            } catch (_: Exception) {
                player.playWhenReady = false
            } finally {
                recoveringRemotePlayback = false
            }
        }
    }

    private fun closeRemoteSession() {
        val id = remoteSessionId ?: return
        remoteSessionId = null
        remoteCatalogBookId = null
        val resolver = remoteResolver ?: return
        serviceScope.launch { runCatching { resolver.closeSession(id) } }
    }

    private suspend fun closeRemoteSessionAndWait() {
        val id = remoteSessionId ?: return
        remoteSessionId = null
        remoteResolver?.let { runCatching { it.closeSession(id) } }
    }

    private class DynamicRemoteDataSourceFactory(
        private val resolver: () -> RemotePlaybackResolver?,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            val activeResolver = resolver() ?: throw java.io.IOException("Remote playback is not configured")
            return activeResolver.dataSourceFactory().createDataSource()
        }
    }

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
