package com.moltrax.relaytrax.delivery

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.moltrax.relaytrax.RelayTraxApplication
import com.moltrax.relaytrax.di.StartupState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** Something that makes sure the daily retention job is scheduled. Idempotent. */
fun interface RetentionScheduler {
    fun schedule()
}

/** One unique daily job, only while the battery is not low. It carries no input data. */
class WorkManagerRetentionScheduler(context: Context) : RetentionScheduler {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    override fun schedule() {
        val request = PeriodicWorkRequestBuilder<RetentionJob>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        workManager.enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    companion object {
        const val UNIQUE_NAME: String = "relaytrax-retention"
    }
}

/** Runs the retention pass; it reads the retention period from settings each time it runs. */
class RetentionJob(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as RelayTraxApplication).container
        return try {
            container.start()
            val ready = container.startup.value as? StartupState.Ready ?: return Result.retry()
            ready.repositories.delivery.retention.runOnce()
            Result.success()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
