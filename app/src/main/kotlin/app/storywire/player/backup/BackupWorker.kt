package app.storywire.player.backup

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.storywire.player.StorywireApplication
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as StorywireApplication
        val uri = inputData.getString("tree")?.toUri() ?: return@withContext Result.failure()
        var target: DocumentFile? = null
        try {
            val folder = requireNotNull(DocumentFile.fromTreeUri(app, uri))
            val file = requireNotNull(folder.createFile("application/zip", "Storywire-${System.currentTimeMillis()}.zip"))
            target = file
            requireNotNull(app.contentResolver.openOutputStream(file.uri)).use { ListeningBackup(app.container).write(it) }
            status(app, "Last backup completed ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date())}")
            Result.success()
        } catch (error: Exception) {
            runCatching { target?.delete() }
            if (error is CancellationException) throw error
            status(app, "Backup failed. Check folder access and free space.")
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val NAME = "weekly-listening-backup"

        fun status(context: Context, message: String? = null): String {
            val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            if (message != null) prefs.edit { putString("status", message) }
            return prefs.getString("status", null).orEmpty()
        }

        fun schedule(context: Context, folder: Uri?) {
            val manager = WorkManager.getInstance(context)
            if (folder == null) {
                manager.cancelUniqueWork(NAME)
                status(context, "")
            } else {
                context.contentResolver.takePersistableUriPermission(folder,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                val request = PeriodicWorkRequestBuilder<BackupWorker>(7, TimeUnit.DAYS)
                    .setInputData(workDataOf("tree" to folder.toString())).build()
                status(context, "Weekly backups scheduled")
                manager.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
            }
        }
    }
}
