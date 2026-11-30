package app.lectura.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lectura.LecturaApp
import java.util.concurrent.TimeUnit

/**
 * Hourly progress sync in the background on Wi-Fi, so the web version is fresh even if the phone isn't opened
 * (say, its battery runs out later). Away from home the Mac isn't found and the run just ends.
 */
class ProgressSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        LecturaApp.instance.progressSync.run()
        LecturaApp.instance.wordChecks.flush() // translation checks that waited for the Mac
        return Result.success() // a miss is normal (not at home); the next hour tries again
    }

    companion object {
        private const val WORK = "progress-sync"

        fun schedule(ctx: Context) {
            val request = PeriodicWorkRequestBuilder<ProgressSyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
