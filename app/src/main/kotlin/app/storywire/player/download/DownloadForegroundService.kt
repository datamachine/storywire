package app.storywire.player.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.storywire.player.StorywireApplication
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        DownloadNotification.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val bookId = intent?.getStringExtra(DownloadScheduler.EXTRA_BOOK_ID)
        if (bookId.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val notification = DownloadNotification.progress(this, bookId, 0L, null)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                DownloadNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(DownloadNotification.NOTIFICATION_ID, notification)
        }
        val app = application as StorywireApplication
        serviceScope.launch {
            app.container.offlineDownloadRepository.observeDownload(bookId).collectLatest { download ->
                if (download != null) {
                    getSystemService(android.app.NotificationManager::class.java).notify(
                        DownloadNotification.NOTIFICATION_ID,
                        DownloadNotification.progress(this@DownloadForegroundService, bookId, download.bytesDownloaded, download.totalBytes),
                    )
                }
            }
        }
        serviceScope.launch {
            val result = app.container.downloadCoordinator.runOnce(bookId)
            getSystemService(android.app.NotificationManager::class.java).notify(
                DownloadNotification.NOTIFICATION_ID,
                DownloadNotification.finished(this@DownloadForegroundService, "Offline download", result.isSuccess),
            )
            stopForeground(STOP_FOREGROUND_DETACH)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
