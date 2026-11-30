package com.moltrax.relaytrax.delivery.testing

import com.moltrax.relaytrax.delivery.DeliveryEvent
import com.moltrax.relaytrax.delivery.DeliveryStateMachine
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.InsertResult
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.DeliveryRepository
import com.moltrax.relaytrax.domain.ports.EventRepository
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class InMemoryEventRepository : EventRepository {
    private val events = linkedMapOf<String, SafeNotice>()

    override suspend fun insertIfAbsent(notice: SafeNotice): Outcome<InsertResult> {
        val existing = events[notice.eventId.value]
            ?: return Outcome.Success(InsertResult.Inserted).also { events[notice.eventId.value] = notice }
        return if (existing == notice) {
            Outcome.Success(InsertResult.AlreadyPresent)
        } else {
            Outcome.Failure(Failure(FailureKind.CONFLICT, "Event identity already has a different payload"))
        }
    }

    override suspend fun get(id: EventId): Outcome<SafeNotice> =
        events[id.value]?.let { Outcome.Success(it) }
            ?: Outcome.Failure(Failure(FailureKind.NOT_FOUND, "Event not found"))

    fun remove(id: EventId) {
        events.remove(id.value)
    }
}

/**
 * Follows the same rules as the Room repository: all-or-nothing fan-out, one active claim per
 * row, compare-and-set saves and completions, and the explicit authority-change mapping.
 * Every operation is serialized, standing in for a database transaction.
 */
class InMemoryDeliveryRepository(
    private val events: InMemoryEventRepository,
    private val clock: Clock,
) : DeliveryRepository {

    private val lock = Mutex()
    private val rows = linkedMapOf<String, DeliveryRecord>()
    private var next = 1

    val all: List<DeliveryRecord> get() = rows.values.toList()

    fun put(record: DeliveryRecord) {
        rows[record.id.value] = record
    }

    fun removeAll(ids: List<DeliveryId>) {
        ids.forEach { rows.remove(it.value) }
    }

    override suspend fun enqueueAll(
        notice: SafeNotice,
        authorities: List<DeliveryAuthority>,
        now: Instant,
    ): Outcome<FanoutResult> = lock.withLock {
        if (authorities.isEmpty()) {
            return@withLock Outcome.Success(FanoutResult.Rejected(Failure(FailureKind.NO_RECIPIENT, "No recipient")))
        }
        if (authorities.map { it.approvalId }.toSet().size != authorities.size) {
            return@withLock Outcome.Success(FanoutResult.Rejected(Failure(FailureKind.VALIDATION, "Duplicate recipient")))
        }
        val known = events.get(notice.eventId)
        if (known is Outcome.Success && known.value != notice) {
            return@withLock Outcome.Success(FanoutResult.Rejected(Failure(FailureKind.CONFLICT, "Conflicting event")))
        }
        val existingFor = authorities.associateWith { authority ->
            rows.values.firstOrNull { it.eventId == notice.eventId && it.approvalId == authority.approvalId }
        }
        val needed = existingFor.values.count { it == null }
        if (outstanding() + needed > Limits.MAX_OUTSTANDING_DELIVERIES) {
            return@withLock Outcome.Success(FanoutResult.Rejected(Failure(FailureKind.QUEUE_FULL, "The queue is full")))
        }

        events.insertIfAbsent(notice)
        val result = linkedMapOf<RecipientId, DeliveryId>()
        for ((authority, existing) in existingFor) {
            val record = existing ?: DeliveryRecord(
                id = DeliveryId("delivery-${next++}"),
                eventId = notice.eventId,
                feature = notice.feature,
                approvalId = authority.approvalId,
                approvalGeneration = authority.approvalGeneration,
                consentGeneration = authority.consentGeneration,
                tokenGeneration = authority.tokenGeneration,
                policyVersion = authority.policyVersion,
                state = DeliveryState.PENDING,
                attempt = 0,
                manualRetryCount = 0,
                nextDueAt = now,
                expiresAt = now.plus(Duration.ofDays(Limits.DELIVERY_EXPIRY_DAYS)),
                leaseId = null,
                leaseUntil = null,
                ambiguity = null,
                safeError = null,
                remoteMessageId = null,
                createdAt = now,
                updatedAt = now,
            ).also { rows[it.id.value] = it }
            result[authority.approvalId] = record.id
        }
        Outcome.Success(FanoutResult.Enqueued(result))
    }

    override suspend fun get(id: DeliveryId): Outcome<DeliveryRecord> = lock.withLock {
        rows[id.value]?.let { Outcome.Success(it) }
            ?: Outcome.Failure(Failure(FailureKind.NOT_FOUND, "Delivery not found"))
    }

    override suspend fun claimDue(
        now: Instant,
        leaseId: String,
        leaseDuration: Duration,
        limit: Int,
    ): List<DeliveryRecord> = lock.withLock {
        rows.values
            .filter { (it.state == DeliveryState.PENDING || it.state == DeliveryState.RETRYING) }
            .filter { !it.nextDueAt.isAfter(now) && now.isBefore(it.expiresAt) }
            .sortedBy { it.nextDueAt }
            .take(limit)
            .mapNotNull { row ->
                when (val claimed = DeliveryStateMachine.transition(row, DeliveryEvent.Claim(leaseId, leaseDuration), now)) {
                    is Outcome.Failure -> null
                    is Outcome.Success -> claimed.value.also { rows[it.id.value] = it }
                }
            }
    }

    override suspend fun recoverStale(now: Instant): Outcome<Int> = lock.withLock {
        var count = 0
        for (row in rows.values.toList()) {
            val recovered = DeliveryStateMachine.transition(row, DeliveryEvent.LeaseExpired, now)
            if (recovered is Outcome.Success) {
                rows[row.id.value] = recovered.value
                count++
            }
        }
        Outcome.Success(count)
    }

    override suspend fun cancelInvalidated(change: AuthorityChange, now: Instant): Outcome<Int> = lock.withLock {
        val affected = rows.values.filter { row ->
            when (change) {
                is AuthorityChange.ConsentChanged -> row.feature == change.feature
                is AuthorityChange.ApprovalRevoked -> row.approvalId == change.approvalId
                is AuthorityChange.TokenReplaced -> row.tokenGeneration == change.oldGeneration
                is AuthorityChange.PolicyChanged -> row.policyVersion != change.newVersion
                AuthorityChange.MonitoringStopped -> true
            }
        }
        Outcome.Success(cancelAll(affected, now))
    }

    override suspend fun cancelStaleToken(current: TokenGeneration, now: Instant): Outcome<Int> = lock.withLock {
        Outcome.Success(cancelAll(rows.values.filter { it.tokenGeneration != current }, now))
    }

    override suspend fun expireDue(now: Instant): Outcome<Int> = lock.withLock {
        var count = 0
        for (row in rows.values.toList()) {
            val expired = DeliveryStateMachine.transition(row, DeliveryEvent.Expire, now)
            if (expired is Outcome.Success) {
                rows[row.id.value] = expired.value
                count++
            }
        }
        Outcome.Success(count)
    }

    override suspend fun countOutstanding(): Int = lock.withLock { outstanding() }

    override suspend fun nextDueAt(): Instant? = lock.withLock {
        rows.values
            .filter { it.state == DeliveryState.PENDING || it.state == DeliveryState.RETRYING }
            .minOfOrNull { it.nextDueAt }
    }

    override suspend fun save(record: DeliveryRecord, expectedUpdatedAt: Instant): Outcome<Unit> = lock.withLock {
        val current = rows[record.id.value]
            ?: return@withLock Outcome.Failure(Failure(FailureKind.NOT_FOUND, "Delivery not found"))
        if (current.updatedAt != expectedUpdatedAt) {
            return@withLock Outcome.Failure(Failure(FailureKind.CONFLICT, "Delivery changed concurrently"))
        }
        rows[record.id.value] = record
        Outcome.Success(Unit)
    }

    override suspend fun complete(id: DeliveryId, leaseId: String, outcome: SendOutcome): Outcome<Unit> = lock.withLock {
        val current = rows[id.value]
            ?: return@withLock Outcome.Failure(Failure(FailureKind.NOT_FOUND, "Delivery not found"))
        val clockNow = clock.now()
        val event = when (outcome) {
            is SendOutcome.Sent -> DeliveryEvent.Sent(leaseId, outcome.remoteMessageId)
            is SendOutcome.Permanent -> DeliveryEvent.FailPermanently(leaseId, outcome.failure)
            is SendOutcome.Ambiguous -> DeliveryEvent.MarkAmbiguous(leaseId, outcome.reason, outcome.failure)
            is SendOutcome.Retryable -> {
                val delay = outcome.retryAfter ?: Duration.ofSeconds(Limits.RETRY_BASE_SECONDS)
                val dueAt = clockNow.plus(delay)
                val exhausted = current.attempt + 1 >= Limits.MAX_AUTOMATIC_ATTEMPTS || !dueAt.isBefore(current.expiresAt)
                if (exhausted) DeliveryEvent.FailPermanently(leaseId, outcome.failure)
                else DeliveryEvent.RetryLater(leaseId, outcome.failure, dueAt)
            }
        }
        when (val next = DeliveryStateMachine.transition(current, event, clockNow)) {
            is Outcome.Failure -> next
            is Outcome.Success -> {
                rows[id.value] = next.value
                Outcome.Success(Unit)
            }
        }
    }

    private fun outstanding(): Int = rows.values.count {
        it.state == DeliveryState.PENDING || it.state == DeliveryState.SENDING ||
            it.state == DeliveryState.RETRYING || it.state == DeliveryState.AMBIGUOUS
    }

    private fun cancelAll(affected: List<DeliveryRecord>, now: Instant): Int {
        var count = 0
        for (row in affected) {
            val cancelled = DeliveryStateMachine.transition(row, DeliveryEvent.Cancel, now)
            if (cancelled is Outcome.Success) {
                rows[row.id.value] = cancelled.value
                count++
            }
        }
        return count
    }
}
