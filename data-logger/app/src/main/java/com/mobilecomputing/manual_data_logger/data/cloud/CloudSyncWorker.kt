package com.mobilecomputing.manual_data_logger.data.cloud

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mobilecomputing.manual_data_logger.data.db.AppDatabase
import java.util.concurrent.TimeUnit

/**
 * The daily upload, and the download of the cycles. Android runs it about once a day, when there is a network and the battery is
 * not low, even if the app is closed. The exact time is the system's choice.
 */
class CloudSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val sync = CloudSync.create(applicationContext, AppDatabase.getDatabase(applicationContext))
            ?: return Result.success() // no CLOUD_URL in this build: nothing to do
        val sent = sync.syncNow()
        CycleDownload.get(applicationContext).downloadIfStale()
        return when (sent) {
            is CloudSync.Result.Ok -> Result.success()
            // A wrong clock does not fix itself in a few minutes: the next daily run tries again.
            is CloudSync.Result.ClockSkew -> Result.success()
            is CloudSync.Result.Offline, is CloudSync.Result.Busy ->
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val NAME = "cloud-sync-daily"
        private const val MAX_ATTEMPTS = 4

        /** Safe to call at every launch: KEEP leaves an existing schedule alone. */
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<CloudSyncWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
