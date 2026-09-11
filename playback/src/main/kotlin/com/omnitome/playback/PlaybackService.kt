package com.omnitome.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionError
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Hosts the ExoPlayer and MediaSession so playback survives Activity recreation, backgrounding,
 * and screen-off. The UI drives this service through a MediaController — never the ExoPlayer
 * directly.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var remoteResolver: RemotePlaybackResolver? = null
    private var remoteSessionId: String? = null
    private var remoteRequest: RemotePlaybackCommands.Request? = null
    private var remoteRecoveryUsed = false
    private var recoveringRemotePlayback = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        remoteResolver = (application as? PlaybackServiceDependencies)?.remotePlaybackResolver()

        val dataSourceFactory = DefaultDataSource.Factory(this, DynamicRemoteDataSourceFactory { remoteResolver })
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory))
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        val sessionBuilder = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    if (customCommand.customAction != RemotePlaybackCommands.PLAY_SOURCE) {
                        return com.google.common.util.concurrent.Futures.immediateFuture(
                            SessionResult(SessionError.ERROR_NOT_SUPPORTED),
                        )
                    }
                    if (controller.packageName != packageName) {
                        return com.google.common.util.concurrent.Futures.immediateFuture(
                            SessionResult(SessionError.ERROR_PERMISSION_DENIED),
                        )
                    }
                    val result = SettableFuture.create<SessionResult>()
                    serviceScope.launch {
                        try {
                            handleRemotePlay(player, RemotePlaybackCommands.parse(args))
                            result.set(SessionResult(SessionResult.RESULT_SUCCESS))
                        } catch (_: Exception) {
                            result.set(SessionResult(SessionError.ERROR_IO))
                        }
                    }
                    return result
                }
            })
        launchPendingIntent()?.let(sessionBuilder::setSessionActivity)

        mediaSession = sessionBuilder.build()

        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == androidx.media3.common.Player.STATE_IDLE && remoteSessionId != null && !recoveringRemotePlayback) {
                    closeRemoteSession()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (remoteSessionId != null && !remoteRecoveryUsed && !recoveringRemotePlayback) {
                    recoverRemotePlayback(player)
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
        closeRemoteSession()
        serviceScope.cancel()
        mediaSession?.let {
            it.player.release()
            it.release()
            mediaSession = null
        }
        super.onDestroy()
    }

    private suspend fun handleRemotePlay(
        player: androidx.media3.common.Player,
        request: RemotePlaybackCommands.Request,
    ) {
        remoteResolver = (application as? PlaybackServiceDependencies)?.remotePlaybackResolver()
        val resolver = remoteResolver ?: error("Remote playback is not configured")
        closeRemoteSessionAndWait()
        val resolved = resolver.openBook(request.ref)
        require(resolved.book == request.ref) { "Remote playback returned a different book" }
        require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
        remoteRequest = request
        remoteRecoveryUsed = false
        remoteSessionId = resolved.id
        player.setMediaItems(MediaItems.forResolvedSession(request.title, request.author, resolved))
        player.setPlaybackSpeed(request.speed)
        player.prepare()
        player.seekTo(request.partIndex.coerceIn(0, resolved.parts.lastIndex), request.partOffsetMs)
        player.playWhenReady = request.startPlaying
    }

    /** Reopens an expired source session once, preserving the current part and offset. */
    private fun recoverRemotePlayback(player: androidx.media3.common.Player) {
        val request = remoteRequest ?: return
        val resolver = remoteResolver ?: return
        remoteRecoveryUsed = true
        recoveringRemotePlayback = true
        val partIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        val partOffsetMs = player.currentPosition.coerceAtLeast(0L)
        val speed = player.playbackParameters.speed
        val startPlaying = player.playWhenReady
        serviceScope.launch {
            try {
                val oldSessionId = remoteSessionId
                remoteSessionId = null
                if (oldSessionId != null) runCatching { resolver.closeSession(oldSessionId) }
                val resolved = resolver.openBook(request.ref)
                require(resolved.parts.isNotEmpty()) { "Remote playback returned no parts" }
                remoteSessionId = resolved.id
                player.setMediaItems(MediaItems.forResolvedSession(request.title, request.author, resolved))
                player.setPlaybackSpeed(speed)
                player.prepare()
                player.seekTo(partIndex.coerceIn(0, resolved.parts.lastIndex), partOffsetMs)
                player.playWhenReady = startPlaying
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
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
