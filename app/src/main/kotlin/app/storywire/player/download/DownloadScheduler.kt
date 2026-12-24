package app.storywire.player.download

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

class DownloadScheduler(context: Context) {
    private val appContext = context.applicationContext

    fun schedule(bookId: String, requiresUnmetered: Boolean = true) {
        require(bookId.isNotBlank()) { "Download book id must not be blank" }
        DownloadNotification.ensureChannel(appContext)
        if (Build.VERSION.SDK_INT >= 34) {
            val extras = PersistableBundle().apply { putString(EXTRA_BOOK_ID, bookId) }
            val builder = JobInfo.Builder(jobId(bookId), ComponentName(appContext, DownloadTransferJobService::class.java))
                .setExtras(extras)
                .setUserInitiated(true)
                .setEstimatedNetworkBytes(1L, 1L)
                .setRequiredNetworkType(
                    if (requiresUnmetered) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY,
                )
            appContext.getSystemService(JobScheduler::class.java).schedule(builder.build())
        } else {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (requiresUnmetered) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(EXTRA_BOOK_ID to bookId))
                .addTag(WORK_TAG)
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                workName(bookId),
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }

    fun cancel(bookId: String) {
        if (Build.VERSION.SDK_INT >= 34) {
            appContext.getSystemService(JobScheduler::class.java).cancel(jobId(bookId))
        } else {
            WorkManager.getInstance(appContext).cancelUniqueWork(workName(bookId))
        }
    }

    private fun workName(bookId: String) = "offline-download-$bookId"

    private fun jobId(bookId: String): Int =
        JOB_ID_BASE + (bookId.hashCode() and 0x3FFF)

    companion object {
        const val EXTRA_BOOK_ID = "offline_book_id"
        const val WORK_TAG = "offline-download"
        internal const val JOB_ID_BASE = 42_000
    }
}
