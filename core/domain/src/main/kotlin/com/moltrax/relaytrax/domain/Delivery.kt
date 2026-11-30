package com.moltrax.relaytrax.domain

import java.time.Instant

enum class DeliveryState {
    PENDING,
    SENDING,
    RETRYING,
    SENT,
    FAILED,
    AMBIGUOUS,
    CANCELLED,
    EXPIRED,
}

/**
 * One destination delivery.
 *
 * [feature] is read from the events row; the deliveries table does not duplicate it.
 * [ambiguity] is non-null exactly while the state is [DeliveryState.AMBIGUOUS].
 */
data class DeliveryRecord(
    val id: DeliveryId,
    val eventId: EventId,
    val feature: Feature,
    val approvalId: RecipientId,
    val approvalGeneration: Long,
    val consentGeneration: Long,
    val tokenGeneration: TokenGeneration,
    val policyVersion: Int,
    val state: DeliveryState,
    val attempt: Int,
    val manualRetryCount: Int,
    val nextDueAt: Instant,
    val expiresAt: Instant,
    val leaseId: String?,
    val leaseUntil: Instant?,
    val ambiguity: AmbiguityReason?,
    val safeError: String?,
    val remoteMessageId: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        require(approvalGeneration >= 1) { "approval generation starts at 1" }
        require(consentGeneration >= 1) { "consent generation starts at 1" }
        require(tokenGeneration.value >= 1) { "a delivery requires a token generation" }
        require(policyVersion >= 1) { "a delivery requires a policy version" }
        require(attempt >= 0) { "attempt must not be negative" }
        require(manualRetryCount in 0..3) { "manual retries are bounded to 0..3" }
        require((state == DeliveryState.AMBIGUOUS) == (ambiguity != null)) {
            "ambiguity must be present exactly for an ambiguous delivery"
        }
        require((leaseId == null) == (leaseUntil == null)) {
            "leaseId and leaseUntil must be paired"
        }
        leaseId?.let { Validation.requireSafeToken(it, 64, "leaseId") }
        safeError?.let { Validation.requireBounded(it, 1, 256, "safeError") }
        remoteMessageId?.let { Validation.requireSafeToken(it, 64, "remoteMessageId") }
        require(!expiresAt.isBefore(createdAt)) { "expiry must not precede creation" }
    }
}

sealed interface InsertResult {
    data object Inserted : InsertResult
    data object AlreadyPresent : InsertResult
}

sealed interface FanoutResult {
    data class Enqueued(val perRecipient: Map<RecipientId, DeliveryId>) : FanoutResult
    data class Rejected(val failure: Failure) : FanoutResult
}
