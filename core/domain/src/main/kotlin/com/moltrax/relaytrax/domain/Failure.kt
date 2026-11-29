package com.moltrax.relaytrax.domain

/**
 * Safe, bounded failure description.
 *
 * [safeMessage] must not contain tokens, chat IDs, phone numbers, SMS content or raw
 * exception text. Character allowlisting is enforced by the P10 diagnostic sanitizer; P00
 * enforces the shared length bound so an unbounded message cannot be constructed.
 */
data class Failure(
    val kind: FailureKind,
    val safeMessage: String,
) {
    init {
        require(safeMessage.length in 1..MAX_SAFE_MESSAGE_LENGTH) {
            "safeMessage must contain 1..$MAX_SAFE_MESSAGE_LENGTH characters"
        }
    }

    companion object {
        const val MAX_SAFE_MESSAGE_LENGTH: Int = 256
    }
}
