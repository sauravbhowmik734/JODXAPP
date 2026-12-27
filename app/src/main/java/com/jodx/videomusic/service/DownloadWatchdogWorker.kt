package com.jodx.videomusic.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Constraints
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jodx.videomusic.data.DownloadRepository
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * v1.78: a second line of defence for downloads. WorkManager survives the app
 * process being killed (task cleared, memory reclaimed), so if the download
 * service did not come back by itself, this brings the saved queue back and
 * keeps the process busy until it is done. Cancelled as soon as nothing is left.
 */
class DownloadWatchdogWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val repository = DownloadRepository.getInstance(applicationContext)
        if (!repository.hasPendingWork()) return Result.success()
        DownloadService.start(applicationContext)
        var waited = 0L
        while (repository.hasPendingWork() && waited < 9 * 60_000L) {
            delay(2_000L)
            waited += 2_000L
        }
        // A worker may only run about ten minutes; hand over to the next one.
        if (repository.hasPendingWork()) schedule(applicationContext, 5_000L)
        return Result.success()
    }

    companion object {
        private const val NAME = "download-watchdog"

        fun schedule(context: Context, delayMs: Long = 60_000L) {
            runCatching {
                val request = OneTimeWorkRequestBuilder<DownloadWatchdogWorker>()
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
            }
        }

        fun cancel(context: Context) {
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(NAME) }
        }
    }
}
