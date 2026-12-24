package app.storywire.player.download

import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import app.storywire.player.StorywireApplication

class DownloadWorker(
    appContext: android.content.Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val bookId = inputData.getString(DownloadScheduler.EXTRA_BOOK_ID) ?: return Result.failure()
        val app = applicationContext as StorywireApplication
        setForeground(createForegroundInfo(bookId))
        return if (app.container.downloadCoordinator.runOnce(bookId).isSuccess) Result.success() else Result.failure()
    }

    private fun createForegroundInfo(bookId: String): ForegroundInfo {
        val notification = DownloadNotification.progress(applicationContext, bookId, 0L, null)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(
                DownloadNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(DownloadNotification.NOTIFICATION_ID, notification)
        }
    }
}
