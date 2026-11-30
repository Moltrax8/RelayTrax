package com.moltrax.relaytrax.lifecycle

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.moltrax.relaytrax.RelayTraxApplication
import com.moltrax.relaytrax.di.StartupState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** Unique 15-minute periodic work, the platform minimum, scheduled only while degraded on Android 14+. */
class WorkManagerReconciliationScheduler(context: Context) : ReconciliationScheduler {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    override fun schedule() {
        val request = PeriodicWorkRequestBuilder<CallLogReconciliationWorker>(15, TimeUnit.MINUTES).build()
        workManager.enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancel() {
        workManager.cancelUniqueWork(UNIQUE_NAME)
    }

    companion object {
        const val UNIQUE_NAME: String = "relaytrax-calllog-reconcile"
    }
}

/**
 * Catches calls the foreground service could not observe while it was stopped by the system. It
 * reads only rows above the saved watermark and uses the normal policy and queue path.
 */
class CallLogReconciliationWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        when (runOnce()) {
            is Outcome.Success -> Result.success()
            is Outcome.Failure -> if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    suspend fun runOnce(): Outcome<Int> {
        val container = (applicationContext as RelayTraxApplication).container
        container.start()
        val ready = container.startup.value as? StartupState.Ready
            ?: return Outcome.Failure(Failure(FailureKind.STORAGE, "Local data is not open"))
        return ready.repositories.monitoring.reconcileCalls()
    }
}
