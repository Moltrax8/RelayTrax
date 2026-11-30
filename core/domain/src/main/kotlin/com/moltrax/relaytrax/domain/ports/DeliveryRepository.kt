package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import java.time.Duration
import java.time.Instant

/**
 * Delivery persistence.
 *
 * [enqueueAll] is transactional and all-or-nothing. It is idempotent for an identical
 * `(event_id, approval_id)` tuple and rejects a conflicting payload for an existing event.
 */
interface DeliveryRepository {
    suspend fun enqueueAll(
        notice: SafeNotice,
        authorities: List<DeliveryAuthority>,
        now: Instant,
    ): Outcome<FanoutResult>

    suspend fun get(id: DeliveryId): Outcome<DeliveryRecord>

    suspend fun claimDue(
        now: Instant,
        leaseId: String,
        leaseDuration: Duration,
        limit: Int,
    ): List<DeliveryRecord>

    suspend fun recoverStale(now: Instant): Outcome<Int>

    suspend fun cancelInvalidated(change: AuthorityChange, now: Instant): Outcome<Int>

    suspend fun countOutstanding(): Int

    suspend fun save(record: DeliveryRecord, expectedUpdatedAt: Instant): Outcome<Unit>

    suspend fun complete(id: DeliveryId, leaseId: String, outcome: SendOutcome): Outcome<Unit>
}
