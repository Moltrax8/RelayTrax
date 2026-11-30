package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.AuthoritySnapshot
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientId
import java.time.Instant

/** Current local authority for a feature, read fresh each time and never cached across a dispatch. */
interface AuthorityProvider {
    /** Denies unknown: a missing consent, approval or token is a failure, not a default. */
    suspend fun snapshot(feature: Feature, approvalId: RecipientId): Outcome<AuthoritySnapshot>

    /** Currently approved recipients only. An empty list is a valid answer. */
    suspend fun authorities(feature: Feature): Outcome<List<DeliveryAuthority>>
}

/** Source of retry jitter so tests are deterministic. */
interface JitterSource {
    /** A value in `[0, 1)`. */
    fun fraction(): Double
}

/** One audited action. No bodies, tokens, chat ids or phone numbers; detail is 1..256 characters. */
data class AuditEntry(
    val action: String,
    val result: String,
    val detail: String?,
    val at: Instant,
) {
    init {
        require(action.isNotBlank() && action.length <= 64) { "audit action must be 1..64 characters" }
        require(result.isNotBlank() && result.length <= 64) { "audit result must be 1..64 characters" }
        detail?.let { require(it.length in 1..256) { "audit detail must be 1..256 characters" } }
    }
}

interface AuditLog {
    suspend fun record(entry: AuditEntry): Outcome<Unit>
}
