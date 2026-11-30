package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.Failure
import java.time.Duration
import java.time.Instant

/** How an explicit local review closes an ambiguous delivery. It never sends. */
enum class AmbiguousResolution { MARK_FAILED, MARK_CANCELLED }

/** Everything that can change a delivery row. Completion events carry the lease they belong to. */
sealed interface DeliveryEvent {
    data class Claim(val leaseId: String, val leaseDuration: Duration) : DeliveryEvent
    data class Sent(val leaseId: String, val remoteMessageId: String?) : DeliveryEvent
    data class RetryLater(val leaseId: String, val failure: Failure, val dueAt: Instant) : DeliveryEvent
    data class FailPermanently(val leaseId: String, val failure: Failure) : DeliveryEvent
    data class MarkAmbiguous(val leaseId: String, val reason: AmbiguityReason, val failure: Failure) : DeliveryEvent

    /** A cancel while the request may be in flight becomes ambiguous, never cancelled. */
    data object Cancel : DeliveryEvent

    /** Only for a claimed row where it is certain nothing was sent yet. */
    data class AbortBeforeDispatch(val leaseId: String) : DeliveryEvent

    data object Expire : DeliveryEvent
    data object LeaseExpired : DeliveryEvent
    data class ManualRetry(val duplicateRiskAcknowledged: Boolean) : DeliveryEvent
    data class Resolve(val resolution: AmbiguousResolution) : DeliveryEvent
}
