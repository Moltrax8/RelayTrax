package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.ports.AuditEntry
import com.moltrax.relaytrax.domain.ports.AuditLog
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.AuthorityProvider
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.DeliveryRepository
import com.moltrax.relaytrax.domain.ports.TokenAuthority
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Wakes the delivery worker at a time. Idempotent and never carries a payload. */
interface QueueScheduler {
    suspend fun scheduleAt(nextDueAt: Instant)
}

/**
 * Everything that changes the queue outside the worker: enqueue, cancel, explicit retry,
 * explicit resolution and reaction to authority changes. It never sends anything itself.
 *
 * Exactly-once delivery is not claimed. A request that was accepted by Telegram before a cancel
 * or a revoke cannot be recalled; such a row is reported as ambiguous.
 */
class DeliveryCoordinator(
    private val repository: DeliveryRepository,
    private val authority: AuthorityProvider,
    private val tokens: TokenAuthority,
    private val audit: AuditLog,
    private val scheduler: QueueScheduler,
    private val clock: Clock,
) {

    suspend fun enqueue(notice: SafeNotice): Outcome<FanoutResult> {
        val authorities = when (val result = authority.authorities(notice.feature)) {
            is Outcome.Failure -> return result
            is Outcome.Success -> result.value
        }
        if (authorities.isEmpty()) {
            return Outcome.Success(
                FanoutResult.Rejected(Failure(FailureKind.NO_RECIPIENT, "No approved recipient")),
            )
        }
        if (authorities.any { it.policyVersion != notice.policyVersion }) {
            return Outcome.Success(
                FanoutResult.Rejected(Failure(FailureKind.VALIDATION, "The notice uses an outdated policy")),
            )
        }
        val now = clock.now()
        val result = repository.enqueueAll(notice, authorities, now)
        if (result is Outcome.Success && result.value is FanoutResult.Enqueued) scheduler.scheduleAt(now)
        return result
    }

    /** A waiting row is cancelled; a row being sent becomes ambiguous because the request may be out. */
    suspend fun cancel(id: DeliveryId): Outcome<Unit> {
        val before = load(id) ?: return notFound()
        return when (val result = change(before, DeliveryEvent.Cancel)) {
            is Outcome.Failure -> result
            is Outcome.Success -> {
                val inFlight = before.state == DeliveryState.SENDING
                record("delivery.cancel", if (inFlight) "AMBIGUOUS" else "CANCELLED", null)
                Outcome.Success(Unit)
            }
        }
    }

    suspend fun retryManually(id: DeliveryId, duplicateRiskAcknowledged: Boolean): Outcome<DeliveryRecord> {
        val before = load(id) ?: return notFound()
        val snapshot = authority.snapshot(before.feature, before.approvalId)
        if (snapshot is Outcome.Failure) return snapshot
        val decision = DeliveryAuthorization.check(before, (snapshot as Outcome.Success).value)
        if (decision is AuthorizationDecision.Denied) {
            return Outcome.Failure(Failure(FailureKind.CONFLICT, "This delivery is no longer authorized"))
        }
        val result = change(before, DeliveryEvent.ManualRetry(duplicateRiskAcknowledged))
        if (result is Outcome.Success) {
            record("delivery.retry", "PENDING", before.ambiguity?.name)
            scheduler.scheduleAt(result.value.nextDueAt)
        }
        return result
    }

    suspend fun resolveAmbiguous(id: DeliveryId, resolution: AmbiguousResolution): Outcome<DeliveryRecord> {
        val before = load(id) ?: return notFound()
        val result = change(before, DeliveryEvent.Resolve(resolution))
        if (result is Outcome.Success) {
            record("delivery.resolve", resolution.name, before.ambiguity?.name)
        }
        return result
    }

    /** Maps an authority change to the rows it invalidates; a row being sent becomes ambiguous. */
    suspend fun cancelInvalidated(change: AuthorityChange): Outcome<Int> {
        val result = repository.cancelInvalidated(change, clock.now())
        if (result is Outcome.Success && result.value > 0) {
            record("delivery.invalidated", change::class.simpleName.orEmpty().take(60), "rows=${result.value}")
        }
        return result
    }

    /** Startup and after a token rotation: nothing is ever sent with a token it was not queued for. */
    suspend fun reconcileToken(): Outcome<Int> {
        val current = when (val result = tokens.currentGeneration()) {
            is Outcome.Failure -> return result
            is Outcome.Success -> result.value
        }
        val result = repository.cancelStaleToken(current, clock.now())
        if (result is Outcome.Success && result.value > 0) {
            record("delivery.token_reconcile", "CANCELLED", "rows=${result.value}")
        }
        return result
    }

    /** Follows the bus for as long as [scope] lives; a failed handling never ends the collection. */
    fun observe(bus: AuthorityChangeBus, scope: CoroutineScope): Job = scope.launch {
        bus.observe().collect { change ->
            try {
                cancelInvalidated(change)
                if (change is AuthorityChange.TokenReplaced) reconcileToken()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                // Startup reconciliation covers anything missed here.
            }
        }
    }

    private suspend fun load(id: DeliveryId): DeliveryRecord? =
        (repository.get(id) as? Outcome.Success)?.value

    private suspend fun change(before: DeliveryRecord, event: DeliveryEvent): Outcome<DeliveryRecord> {
        val now = clock.now()
        val next = when (val result = DeliveryStateMachine.transition(before, event, now)) {
            is Outcome.Failure -> return result
            is Outcome.Success -> result.value
        }
        return when (val saved = repository.save(next, before.updatedAt)) {
            is Outcome.Failure -> saved
            is Outcome.Success -> Outcome.Success(next)
        }
    }

    private suspend fun record(action: String, result: String, detail: String?) {
        audit.record(AuditEntry(action, result, detail?.take(256)?.ifEmpty { null }, clock.now()))
    }

    private fun notFound(): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.NOT_FOUND, "That delivery does not exist"))
}
