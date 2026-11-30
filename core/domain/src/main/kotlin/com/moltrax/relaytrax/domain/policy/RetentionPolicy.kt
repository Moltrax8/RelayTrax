package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.RetentionCandidate
import com.moltrax.relaytrax.domain.RetentionDecision
import com.moltrax.relaytrax.domain.RetentionDecisionEntry
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.Settings
import java.time.Duration
import java.time.Instant

/**
 * What to do with one stored record, using only the clock value it is given.
 *
 * Deliveries: waiting rows expire at their `expiresAt`; a row being sent is never touched; an
 * ambiguous row is kept until a person resolves it; finished rows (sent, failed, cancelled,
 * expired) are deleted `retentionDays` after their last change. Events age from creation and the
 * store only offers unreferenced ones. Audit and update-history rows are kept 30 days. A row with
 * an active lease is never deleted.
 */
object RetentionPolicy {

    fun evaluate(row: RetentionCandidate, now: Instant, settings: Settings): RetentionDecision =
        evaluate(row, now, settings.retentionDays)

    fun evaluate(row: RetentionCandidate, now: Instant, retentionDays: Int): RetentionDecision {
        val leaseActive = row.leaseUntil?.isAfter(now) == true
        return when (row.kind) {
            RetentionKind.DELIVERY -> when (row.state) {
                DeliveryState.PENDING, DeliveryState.RETRYING ->
                    if (!leaseActive && row.expiresAt != null && !now.isBefore(row.expiresAt)) {
                        RetentionDecision.Expire
                    } else {
                        RetentionDecision.Keep
                    }
                DeliveryState.SENT, DeliveryState.FAILED, DeliveryState.CANCELLED, DeliveryState.EXPIRED ->
                    if (!leaseActive && aged(row.updatedAt, now, Duration.ofDays(retentionDays.toLong()))) {
                        RetentionDecision.Delete
                    } else {
                        RetentionDecision.Keep
                    }
                DeliveryState.SENDING, DeliveryState.AMBIGUOUS, null -> RetentionDecision.Keep
            }
            RetentionKind.EVENT ->
                if (aged(row.createdAt, now, Duration.ofDays(retentionDays.toLong()))) RetentionDecision.Delete else RetentionDecision.Keep
            RetentionKind.AUDIT, RetentionKind.UPDATE ->
                if (aged(row.updatedAt, now, Duration.ofDays(Limits.AUDIT_RETENTION_DAYS))) RetentionDecision.Delete else RetentionDecision.Keep
        }
    }

    /** One decision per `(kind, recordId)`, even if a store hands the same row over twice. */
    fun evaluateAll(rows: List<RetentionCandidate>, now: Instant, settings: Settings): List<RetentionDecisionEntry> =
        rows.distinctBy { it.kind to it.recordId }
            .map { RetentionDecisionEntry(it, evaluate(it, now, settings)) }

    private fun aged(since: Instant, now: Instant, keepFor: Duration): Boolean =
        !now.isBefore(since.plus(keepFor))
}
