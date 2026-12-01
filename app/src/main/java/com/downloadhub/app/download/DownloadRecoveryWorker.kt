package com.downloadhub.app.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.downloadhub.app.DownloadHubApplication
import java.util.concurrent.TimeUnit

class DownloadRecoveryWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? DownloadHubApplication ?: return Result.failure()
        // "Running" rows are left over only when no service is alive to be running them:
        // resetting live ones showed a moving download as Queued. A new service also does
        // this itself. First, because the yt-dlp update below can take minutes.
        if (!DownloadService.isAlive) app.container.database.downloadDao().recoverInterrupted(System.currentTimeMillis())
        DownloadService.start(applicationContext)
        runCatching { app.container.youtubeDownloader.updateYtDlpIfNeeded() }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "download-hub-recovery"

        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<DownloadRecoveryWorker>()
                .setInitialDelay(1, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
