package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RetentionDecision
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.RetentionReport
import com.moltrax.relaytrax.domain.policy.RetentionPolicy
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.RetentionStore
import com.moltrax.relaytrax.domain.ports.SettingsStore

/**
 * Applies the retention policy in small batches, deliveries first so that events nothing refers to
 * any more are caught by the event pass of the same run.
 *
 * Every store hands out the oldest candidates first, so a batch in which nothing is old enough
 * means nothing behind it is either; the loop stops there. A hard cap on batches per kind keeps one
 * run bounded even if a row refuses to be deleted.
 */
class RetentionWorker(
    private val store: RetentionStore,
    private val settings: SettingsStore,
    private val clock: Clock,
) {

    suspend fun runOnce(): Outcome<RetentionReport> {
        val current = settings.get()
        var events = 0
        var deliveries = 0
        var audits = 0
        var updates = 0
        var expired = 0

        for (kind in ORDER) {
            for (pass in 0 until MAX_BATCHES_PER_KIND) {
                val now = clock.now()
                val batch = store.nextBatch(kind, now, Limits.RETENTION_BATCH)
                if (batch.isEmpty()) break
                val decisions = RetentionPolicy.evaluateAll(batch, now, current)
                if (decisions.all { it.decision == RetentionDecision.Keep }) break

                val report = when (val applied = store.apply(decisions)) {
                    is Outcome.Failure -> return applied
                    is Outcome.Success -> applied.value
                }
                events += report.eventsDeleted
                deliveries += report.deliveriesDeleted
                audits += report.auditsDeleted
                updates += report.updatesDeleted
                expired += report.expired
            }
        }
        return Outcome.Success(RetentionReport(events, deliveries, audits, updates, expired))
    }

    private companion object {
        val ORDER = listOf(RetentionKind.DELIVERY, RetentionKind.EVENT, RetentionKind.AUDIT, RetentionKind.UPDATE)
        const val MAX_BATCHES_PER_KIND = 20
    }
}
