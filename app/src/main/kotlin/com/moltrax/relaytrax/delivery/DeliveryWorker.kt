package com.moltrax.relaytrax.delivery

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.moltrax.relaytrax.RelayTraxApplication
import com.moltrax.relaytrax.di.StartupState
import kotlinx.coroutines.CancellationException

/**
 * Runs one bounded batch. Cancellation is propagated; an interrupted send is left as an expired
 * lease, which the next run turns into an ambiguous row instead of resending it.
 */
class DeliveryWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as RelayTraxApplication).container
        return try {
            container.start()
            val ready = container.startup.value as? StartupState.Ready
                ?: return retryOrGiveUp()
            val summary = ready.repositories.delivery.runner.runBatch()
            summary.nextDueAt?.let { ready.repositories.delivery.scheduler.scheduleAt(it) }
            Result.success()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            retryOrGiveUp()
        }
    }

    private fun retryOrGiveUp(): Result =
        if (runAttemptCount < MAX_RUN_ATTEMPTS) Result.retry() else Result.failure()

    private companion object {
        const val MAX_RUN_ATTEMPTS = 5
    }
}
