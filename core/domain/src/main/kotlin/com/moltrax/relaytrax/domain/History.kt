package com.moltrax.relaytrax.domain

import java.time.Instant

data class Cursor(val value: String) {
    init {
        Validation.requireSafeToken(value, 256, "cursor")
    }
}

data class HistoryItem(
    val id: DeliveryId,
    val eventId: EventId,
    val feature: Feature,
    val occurredAt: Instant,
    val deviceLabel: String,
    val recipientLabel: String,
    val state: DeliveryState,
    val ambiguity: AmbiguityReason?,
    val safeError: String?,
    val remoteMessageId: String?,
    val canRetry: Boolean,
) {
    init {
        Validation.requireBounded(deviceLabel, 1, 64, "deviceLabel")
        Validation.requireBounded(recipientLabel, 1, 128, "recipientLabel")
        require((state == DeliveryState.AMBIGUOUS) == (ambiguity != null)) {
            "ambiguity must be present exactly for an ambiguous item"
        }
        safeError?.let { Validation.requireBounded(it, 1, 256, "safeError") }
        remoteMessageId?.let { Validation.requireSafeToken(it, 64, "remoteMessageId") }
    }
}

data class HistoryFilter(
    val feature: Feature?,
    val state: DeliveryState?,
    val from: Instant?,
    val to: Instant?,
    val query: String?,
) {
    init {
        query?.let { require(it.length <= 64) { "search query is limited to 64 characters" } }
    }
}

data class Page<T>(val items: List<T>, val nextCursor: Cursor?)

data class LocalStats(
    val total: Long,
    val sent: Long,
    val pending: Long,
    val sending: Long,
    val retrying: Long,
    val ambiguous: Long,
    val failed: Long,
    val cancelled: Long,
    val expired: Long,
) {
    init {
        val counted = sent + pending + sending + retrying + ambiguous + failed + cancelled + expired
        require(counted == total) { "local stats total must equal the sum of the fields" }
        require(listOf(total, sent, pending, sending, retrying, ambiguous, failed, cancelled, expired)
            .all { it >= 0 }) { "local stats must not be negative" }
    }

    companion object {
        val EMPTY = LocalStats(0, 0, 0, 0, 0, 0, 0, 0, 0)
    }
}
