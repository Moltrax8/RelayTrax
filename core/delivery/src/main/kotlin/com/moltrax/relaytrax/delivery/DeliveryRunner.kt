package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.AuthoritySnapshot
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.ports.AuthorityProvider
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.DeliveryRepository
import com.moltrax.relaytrax.domain.ports.EventRepository
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.NotificationTransport
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException

data class RunSummary(
    val claimed: Int,
    val sent: Int,
    val retrying: Int,
    val failed: Int,
    val ambiguous: Int,
    val abortedUnauthorized: Int,
    val leaseLost: Int,
    /** When the worker should run again, or null when nothing is waiting. */
    val nextDueAt: Instant?,
)

/**
 * One bounded batch of the delivery worker.
 *
 * It expires and recovers first, claims at most [Limits.WORKER_BATCH] rows under a two-minute
 * lease, re-checks authorization after the claim and again right before the request, then
 * records exactly one outcome per row. A lost lease means someone cancelled or recovered the row
 * meanwhile: the result is discarded and the row stays as that other change left it.
 */
class DeliveryRunner(
    private val repository: DeliveryRepository,
    private val events: EventRepository,
    private val authority: AuthorityProvider,
    private val transport: NotificationTransport,
    private val retryPolicy: RetryPolicy,
    private val clock: Clock,
    private val ids: IdFactory,
) {

    suspend fun runBatch(): RunSummary {
        val start = clock.now()
        repository.expireDue(start)
        repository.recoverStale(start)

        val leaseId = ids.next().filter { it.isLetterOrDigit() || it in "-_.:" }.take(64).ifEmpty { "lease" }
        val claimed = repository.claimDue(start, leaseId, Duration.ofSeconds(Limits.CLAIM_LEASE_SECONDS), Limits.WORKER_BATCH)

        var sent = 0
        var retrying = 0
        var failed = 0
        var ambiguous = 0
        var aborted = 0
        var lost = 0

        for (record in claimed) {
            when (process(record, leaseId)) {
                Result.SENT -> sent++
                Result.RETRYING -> retrying++
                Result.FAILED -> failed++
                Result.AMBIGUOUS -> ambiguous++
                Result.ABORTED -> aborted++
                Result.LOST -> lost++
            }
        }

        val next = repository.nextDueAt()
        // A full batch means more may already be due.
        val schedule = if (claimed.size >= Limits.WORKER_BATCH) clock.now() else next
        return RunSummary(claimed.size, sent, retrying, failed, ambiguous, aborted, lost, schedule)
    }

    private enum class Result { SENT, RETRYING, FAILED, AMBIGUOUS, ABORTED, LOST }

    private suspend fun process(record: DeliveryRecord, leaseId: String): Result {
        // Check 1: at dequeue.
        val first = authorize(record)
        if (first !is Authorized) return abort(record, leaseId, first)

        val notice = when (val read = events.get(record.eventId)) {
            is Outcome.Failure -> return finish(record, leaseId, SendOutcome.Permanent(Failure(FailureKind.VERIFICATION, "The notice could not be read")))
            is Outcome.Success -> read.value
        }

        // Check 2: immediately before dispatch, with fresh authority.
        val second = authorize(record)
        if (second !is Authorized) return abort(record, leaseId, second)

        val destination = ApprovedDestination(
            approvalId = record.approvalId,
            chatId = second.snapshot.approval.privateChatId,
            generation = record.approvalGeneration,
            expectedTokenGeneration = record.tokenGeneration,
        )
        val outcome = dispatch(notice, destination)
        return finish(record, leaseId, outcome)
    }

    private suspend fun dispatch(notice: SafeNotice, destination: ApprovedDestination): SendOutcome = try {
        transport.send(notice, destination)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        // The request may have left the device, so this can never be a plain retry.
        SendOutcome.Ambiguous(AmbiguityReason.UNKNOWN_ACK, Failure(FailureKind.AMBIGUOUS, "The send did not finish cleanly"))
    }

    private suspend fun finish(record: DeliveryRecord, leaseId: String, outcome: SendOutcome): Result {
        val recorded = when (outcome) {
            is SendOutcome.Retryable -> when (val decision = retryPolicy.next(record, clock.now(), outcome.retryAfter)) {
                is RetryDecision.RetryAt -> SendOutcome.Retryable(outcome.failure, decision.delay)
                is RetryDecision.GiveUp -> SendOutcome.Permanent(outcome.failure)
            }
            else -> outcome
        }
        val stored = repository.complete(record.id, leaseId, recorded)
        if (stored is Outcome.Failure) return Result.LOST
        return when (recorded) {
            is SendOutcome.Sent -> Result.SENT
            is SendOutcome.Retryable -> Result.RETRYING
            is SendOutcome.Permanent -> Result.FAILED
            is SendOutcome.Ambiguous -> Result.AMBIGUOUS
        }
    }

    /** Nothing was sent, so a claimed row can safely be cancelled instead of left ambiguous. */
    private suspend fun abort(record: DeliveryRecord, leaseId: String, verdict: Verdict): Result {
        if (verdict is Unverifiable) {
            // Could not read current authority: try again later rather than guess either way.
            val outcome = SendOutcome.Retryable(Failure(FailureKind.TRANSIENT_NETWORK, "Authority could not be checked"), null)
            return when (finish(record, leaseId, outcome)) {
                Result.LOST -> Result.LOST
                else -> Result.ABORTED
            }
        }
        val cancelled = DeliveryStateMachine.transition(record, DeliveryEvent.AbortBeforeDispatch(leaseId), clock.now())
        if (cancelled is Outcome.Failure) return Result.LOST
        val saved = repository.save((cancelled as Outcome.Success).value, record.updatedAt)
        return if (saved is Outcome.Failure) Result.LOST else Result.ABORTED
    }

    private sealed interface Verdict
    private class Authorized(val snapshot: AuthoritySnapshot) : Verdict
    private data object Denied : Verdict
    private data object Unverifiable : Verdict

    private suspend fun authorize(record: DeliveryRecord): Verdict =
        when (val snapshot = authority.snapshot(record.feature, record.approvalId)) {
            is Outcome.Failure ->
                if (snapshot.failure.kind == FailureKind.NOT_FOUND ||
                    snapshot.failure.kind == FailureKind.NO_RECIPIENT ||
                    snapshot.failure.kind == FailureKind.SECRET_UNAVAILABLE
                ) {
                    Denied
                } else {
                    Unverifiable
                }
            is Outcome.Success ->
                when (DeliveryAuthorization.check(record, snapshot.value)) {
                    AuthorizationDecision.Allowed -> Authorized(snapshot.value)
                    is AuthorizationDecision.Denied -> Denied
                }
        }
}
