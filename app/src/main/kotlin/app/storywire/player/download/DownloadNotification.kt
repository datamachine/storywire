package app.storywire.player.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import app.storywire.playback.R

object DownloadNotification {
    const val CHANNEL_ID = "offline_downloads"
    const val NOTIFICATION_ID = 7301

    fun ensureChannel(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Offline downloads",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Progress for audiobook downloads" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun progress(context: Context, bookId: String, bytes: Long, totalBytes: Long?): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_storywire)
            .setContentTitle("Downloading audiobook")
            .setContentText("Preparing offline playback")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(
                totalBytes?.takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0,
                bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                totalBytes == null,
            )
            .build()

    fun finished(context: Context, title: String, success: Boolean): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_storywire)
            .setContentTitle(title)
            .setContentText(if (success) "Available for offline playback" else "Download needs attention")
            .setAutoCancel(true)
            .build()
}
