package com.moltrax.relaytrax.domain

import java.time.Instant

enum class RetentionKind { EVENT, DELIVERY, AUDIT, UPDATE }

data class RetentionCandidate(
    val recordId: String,
    val kind: RetentionKind,
    val createdAt: Instant,
    val updatedAt: Instant,
    val state: DeliveryState?,
    val leaseUntil: Instant?,
    val expiresAt: Instant?,
) {
    init {
        Validation.requireSafeToken(recordId, 128, "recordId")
    }
}

sealed interface RetentionDecision {
    data object Keep : RetentionDecision
    data object Delete : RetentionDecision
    data object Expire : RetentionDecision
}

data class RetentionDecisionEntry(
    val candidate: RetentionCandidate,
    val decision: RetentionDecision,
)

data class RetentionReport(
    val eventsDeleted: Int,
    val deliveriesDeleted: Int,
    val auditsDeleted: Int,
    val updatesDeleted: Int,
    val expired: Int,
) {
    init {
        require(
            listOf(eventsDeleted, deliveriesDeleted, auditsDeleted, updatesDeleted, expired)
                .all { it >= 0 },
        ) { "retention counts must not be negative" }
    }
}
