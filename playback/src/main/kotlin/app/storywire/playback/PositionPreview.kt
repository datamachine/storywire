package app.storywire.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.storywire.model.Book
import app.storywire.model.records.PositionResolution
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

/** Independent of the recording player. The caller owns the preview coroutine on Main. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
suspend fun previewPosition(
    context: Context,
    book: Book,
    position: PositionResolution.Resolved,
    offline: OfflinePlaybackResolver,
    remote: RemotePlaybackResolver,
    onPlaying: () -> Unit,
) {
    val files = offline.localParts(book)
    val session = if (files == null) book.sourceRef?.let { remote.openBook(it) } else null
    try {
        coroutineContext.ensureActive()
        val builder = ExoPlayer.Builder(context)
        val items = when {
            files != null -> MediaItems.forLocalBook(book, files)
            session != null -> {
                require(session.book == book.sourceRef)
                builder.setMediaSourceFactory(DefaultMediaSourceFactory(session.dataSourceFactory))
                MediaItems.forResolvedSession(book, session)
            }
            else -> MediaItems.forBook(book)
        }
        val player = builder.build()
        try {
            player.setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .setUsage(C.USAGE_MEDIA).build(), true)
            player.setHandleAudioBecomingNoisy(true)
            val clip = items[position.partIndex].buildUpon().setClippingConfiguration(
                androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(position.offsetMs)
                    .setEndPositionMs(position.offsetMs + 12_000L)
                    .build(),
            ).build()
            player.setMediaItem(clip)
            player.prepare()
            player.play()
            var started = false
            check(withTimeoutOrNull(35_000L) {
                while (player.playbackState != Player.STATE_ENDED) {
                    check(player.playerError == null && player.playWhenReady)
                    if (!started && player.isPlaying) {
                        started = true
                        onPlaying()
                    }
                    delay(100)
                }
                started
            } == true)
        } finally {
            player.release()
        }
    } finally {
        if (session != null) withContext(NonCancellable) { remote.closeSession(session) }
    }
}
