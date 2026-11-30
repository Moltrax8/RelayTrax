package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.ports.JitterSource
import java.time.Duration
import java.time.Instant

enum class GiveUpReason { ATTEMPT_BUDGET, EXPIRY }

sealed interface RetryDecision {
    data class RetryAt(val dueAt: Instant, val delay: Duration) : RetryDecision
    data class GiveUp(val reason: GiveUpReason) : RetryDecision
}

/**
 * Bounded exponential backoff: 30 s doubling to a one-hour cap, +/-20% jitter from an injected
 * source, never earlier than the server asked, and never beyond the attempt budget or expiry.
 */
class RetryPolicy(private val jitter: JitterSource) {

    /** [record] is the row as claimed, so `attempt` counts the attempts made before this failure. */
    fun next(record: DeliveryRecord, now: Instant, serverDelay: Duration?): RetryDecision {
        if (record.attempt + 1 >= Limits.MAX_AUTOMATIC_ATTEMPTS) {
            return RetryDecision.GiveUp(GiveUpReason.ATTEMPT_BUDGET)
        }

        val exponent = record.attempt.coerceIn(0, 20)
        val base = (Limits.RETRY_BASE_SECONDS shl exponent).coerceAtMost(Limits.RETRY_CAP_SECONDS)
        val spread = (jitter.fraction().coerceIn(0.0, 0.999_999) * 2.0 - 1.0) * Limits.RETRY_JITTER_FRACTION
        val jittered = (base * 1_000 * (1.0 + spread)).toLong()
        val wanted = maxOf(jittered, serverDelay?.toMillis() ?: 0L)
        val delay = Duration.ofMillis(wanted.coerceIn(0L, Limits.RETRY_CAP_SECONDS * 1_000))

        val dueAt = now.plus(delay)
        if (!dueAt.isBefore(record.expiresAt)) return RetryDecision.GiveUp(GiveUpReason.EXPIRY)
        return RetryDecision.RetryAt(dueAt, delay)
    }
}
