package app.storywire.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.media3.common.Player

internal data class DisconnectedRoute(val address: String, val bookId: String, val time: Long) {
    fun matches(route: String?, currentBook: String?, now: Long): Boolean =
        address.isNotBlank() && address != "02:00:00:00:00:00" && address == route &&
            bookId == currentBook && now - time in 0L..300_000L
}

/** Never infer the media route from the paired-device list. */
@RequiresApi(33)
internal class BluetoothResume(
    context: Context,
    private val player: Player,
    private val enabled: () -> Boolean,
) : AudioDeviceCallback(), Player.Listener {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private var lastRoute: String? = null
    private var pending: DisconnectedRoute? = null

    private fun route(): String? = runCatching {
        audio.getAudioDevicesForAttributes(attributes).singleOrNull()?.takeIf {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }?.address
    }.getOrNull()

    fun start() {
        player.addListener(this)
        audio.registerAudioDeviceCallback(this, handler)
    }

    fun close() {
        audio.unregisterAudioDeviceCallback(this)
        handler.removeCallbacksAndMessages(null)
        player.removeListener(this)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady) {
            pending = null
            lastRoute = route()
        } else {
            val address = lastRoute
            val book = player.currentMediaItem?.let(MediaItems::catalogBookId)
            pending = if (enabled() && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY &&
                address != null && book != null
            ) DisconnectedRoute(address, book, SystemClock.elapsedRealtime()) else null
            lastRoute = null
        }
    }

    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
        handler.postDelayed({
            val address = route()
            if (player.playWhenReady) lastRoute = address
            val resume = pending ?: return@postDelayed
            val id = player.currentMediaItem?.let(MediaItems::catalogBookId)
            if (enabled() && player.playbackState == Player.STATE_READY && audio.mode == AudioManager.MODE_NORMAL &&
                resume.matches(address, id, SystemClock.elapsedRealtime()) &&
                addedDevices.any { it.address == address }
            ) {
                pending = null
                player.play()
            }
        }, 1_000L)
    }
}
