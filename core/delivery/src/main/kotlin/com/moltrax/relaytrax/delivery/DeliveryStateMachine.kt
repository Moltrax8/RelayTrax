package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import java.time.Instant

/**
 * The only definition of which delivery transitions exist.
 *
 * `PENDING`/`RETRYING` -> `SENDING` -> `SENT`/`RETRYING`/`FAILED`/`AMBIGUOUS`;
 * `PENDING`/`RETRYING` -> `CANCELLED`/`EXPIRED`; a cancel of a `SENDING` row is `AMBIGUOUS`;
 * `FAILED` -> `PENDING` and `AMBIGUOUS` -> `PENDING` only by an explicit manual retry (the
 * latter needs a duplicate-risk acknowledgement); `AMBIGUOUS` -> `FAILED`/`CANCELLED` only by
 * explicit resolution. `SENT`, `CANCELLED` and `EXPIRED` are final.
 */
object DeliveryStateMachine {

    fun transition(current: DeliveryRecord, event: DeliveryEvent, now: Instant): Outcome<DeliveryRecord> =
        try {
            apply(current, event, now)
        } catch (error: IllegalArgumentException) {
            // A record that would break its own invariants is a refused transition, never a write.
            refuse("That change is not valid for this delivery")
        }

    private fun apply(current: DeliveryRecord, event: DeliveryEvent, now: Instant): Outcome<DeliveryRecord> {
        val state = current.state
        return when (event) {
            is DeliveryEvent.Claim -> {
                if (state != DeliveryState.PENDING && state != DeliveryState.RETRYING) return refuse()
                if (current.nextDueAt.isAfter(now) || !now.isBefore(current.expiresAt)) return refuse()
                ok(
                    current.copy(
                        state = DeliveryState.SENDING,
                        leaseId = event.leaseId,
                        leaseUntil = now.plus(event.leaseDuration),
                        updatedAt = now,
                    ),
                )
            }

            is DeliveryEvent.Sent -> withLease(current, event.leaseId) {
                current.copy(
                    state = DeliveryState.SENT,
                    attempt = current.attempt + 1,
                    leaseId = null,
                    leaseUntil = null,
                    ambiguity = null,
                    safeError = null,
                    remoteMessageId = event.remoteMessageId,
                    updatedAt = now,
                )
            }

            is DeliveryEvent.RetryLater -> withLease(current, event.leaseId) {
                current.copy(
                    state = DeliveryState.RETRYING,
                    attempt = current.attempt + 1,
                    nextDueAt = minOf(event.dueAt, current.expiresAt),
                    leaseId = null,
                    leaseUntil = null,
                    safeError = event.failure.safeMessage,
                    updatedAt = now,
                )
            }

            is DeliveryEvent.FailPermanently -> withLease(current, event.leaseId) {
                current.copy(
                    state = DeliveryState.FAILED,
                    attempt = current.attempt + 1,
                    leaseId = null,
                    leaseUntil = null,
                    safeError = event.failure.safeMessage,
                    updatedAt = now,
                )
            }

            is DeliveryEvent.MarkAmbiguous -> withLease(current, event.leaseId) {
                current.copy(
                    state = DeliveryState.AMBIGUOUS,
                    attempt = current.attempt + 1,
                    ambiguity = event.reason,
                    leaseId = null,
                    leaseUntil = null,
                    safeError = event.failure.safeMessage,
                    updatedAt = now,
                )
            }

            DeliveryEvent.Cancel -> when (state) {
                DeliveryState.PENDING, DeliveryState.RETRYING -> ok(
                    current.copy(state = DeliveryState.CANCELLED, updatedAt = now),
                )
                DeliveryState.SENDING -> ok(
                    current.copy(
                        state = DeliveryState.AMBIGUOUS,
                        ambiguity = AmbiguityReason.UNKNOWN_ACK,
                        leaseId = null,
                        leaseUntil = null,
                        updatedAt = now,
                    ),
                )
                else -> refuse()
            }

            is DeliveryEvent.AbortBeforeDispatch -> withLease(current, event.leaseId) {
                current.copy(
                    state = DeliveryState.CANCELLED,
                    leaseId = null,
                    leaseUntil = null,
                    updatedAt = now,
                )
            }

            DeliveryEvent.Expire -> {
                val waiting = state == DeliveryState.PENDING || state == DeliveryState.RETRYING
                if (!waiting || now.isBefore(current.expiresAt)) return refuse()
                ok(current.copy(state = DeliveryState.EXPIRED, updatedAt = now))
            }

            DeliveryEvent.LeaseExpired -> {
                val until = current.leaseUntil
                if (state != DeliveryState.SENDING || until == null || !until.isBefore(now)) return refuse()
                ok(
                    current.copy(
                        state = DeliveryState.AMBIGUOUS,
                        ambiguity = AmbiguityReason.LEASE_EXPIRED,
                        leaseId = null,
                        leaseUntil = null,
                        updatedAt = now,
                    ),
                )
            }

            is DeliveryEvent.ManualRetry -> {
                if (state != DeliveryState.FAILED && state != DeliveryState.AMBIGUOUS) return refuse()
                if (state == DeliveryState.AMBIGUOUS && !event.duplicateRiskAcknowledged) {
                    return refuse("Acknowledge the risk of a duplicate message first")
                }
                if (current.manualRetryCount >= Limits.MAX_MANUAL_RETRIES) {
                    return refuse("The manual retry limit has been reached")
                }
                if (!now.isBefore(current.expiresAt)) {
                    return Outcome.Failure(Failure(FailureKind.EXPIRED, "This delivery has expired"))
                }
                ok(
                    current.copy(
                        state = DeliveryState.PENDING,
                        attempt = 0,
                        manualRetryCount = current.manualRetryCount + 1,
                        nextDueAt = now,
                        leaseId = null,
                        leaseUntil = null,
                        ambiguity = null,
                        safeError = null,
                        updatedAt = now,
                    ),
                )
            }

            is DeliveryEvent.Resolve -> {
                if (state != DeliveryState.AMBIGUOUS) return refuse()
                ok(
                    current.copy(
                        state = when (event.resolution) {
                            AmbiguousResolution.MARK_FAILED -> DeliveryState.FAILED
                            AmbiguousResolution.MARK_CANCELLED -> DeliveryState.CANCELLED
                        },
                        ambiguity = null,
                        updatedAt = now,
                    ),
                )
            }
        }
    }

    private inline fun withLease(
        current: DeliveryRecord,
        leaseId: String,
        build: () -> DeliveryRecord,
    ): Outcome<DeliveryRecord> =
        if (current.state != DeliveryState.SENDING || current.leaseId != leaseId) {
            Outcome.Failure(Failure(FailureKind.CONFLICT, "The delivery lease is no longer active"))
        } else {
            ok(build())
        }

    private fun ok(record: DeliveryRecord): Outcome<DeliveryRecord> = Outcome.Success(record)

    private fun refuse(message: String = "That change is not allowed in the current state"): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.CONFLICT, message))
}
