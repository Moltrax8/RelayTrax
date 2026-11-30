package com.moltrax.relaytrax.delivery

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.moltrax.relaytrax.domain.ports.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * One unique, network-constrained job named [UNIQUE_NAME]. It carries no input data: the worker
 * reads rows from the database, so no payload, id or token ever sits in WorkManager's store.
 * Work is chained after a running job instead of cancelling it, so a send in progress is never
 * killed by a reschedule.
 */
class WorkManagerQueueScheduler(
    context: Context,
    private val clock: Clock,
) : QueueScheduler {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    override suspend fun scheduleAt(nextDueAt: Instant) {
        val delay = Duration.between(clock.now(), nextDueAt).coerceAtLeast(Duration.ZERO)
        val request = OneTimeWorkRequestBuilder<DeliveryWorker>()
            .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    companion object {
        const val UNIQUE_NAME: String = "relaytrax-delivery"
    }
}
