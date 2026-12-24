package app.storywire.player.download

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import app.storywire.player.StorywireApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class DownloadTransferJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val bookId = params.extras.getString(DownloadScheduler.EXTRA_BOOK_ID) ?: return false
        val app = application as StorywireApplication
        setNotification(
            params,
            DownloadNotification.NOTIFICATION_ID,
            DownloadNotification.progress(this, bookId, 0L, null),
            JobService.JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        activeJob = serviceScope.launch {
            app.container.downloadCoordinator.runOnce(bookId)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = null
        return true
    }

    override fun onDestroy() {
        activeJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
