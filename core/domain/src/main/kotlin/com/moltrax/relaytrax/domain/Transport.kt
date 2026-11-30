package com.moltrax.relaytrax.domain

enum class AmbiguityReason { LEASE_EXPIRED, NETWORK_TIMEOUT, UNKNOWN_ACK }

/**
 * Destination handed to a transport.
 *
 * The transport must reject a send when the current token generation differs from
 * [expectedTokenGeneration].
 */
data class ApprovedDestination(
    val approvalId: RecipientId,
    val chatId: PrivateChatId,
    val generation: Long,
    val expectedTokenGeneration: TokenGeneration,
) {
    init {
        require(generation >= 1) { "approval generation starts at 1" }
    }
}

sealed interface SendOutcome {
    data class Sent(val remoteMessageId: String?) : SendOutcome {
        init {
            remoteMessageId?.let { Validation.requireSafeToken(it, 64, "remoteMessageId") }
        }
    }

    data class Retryable(
        val failure: Failure,
        val retryAfter: java.time.Duration?,
    ) : SendOutcome

    data class Permanent(val failure: Failure) : SendOutcome

    data class Ambiguous(
        val reason: AmbiguityReason,
        val failure: Failure,
    ) : SendOutcome
}
