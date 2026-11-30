package com.moltrax.relaytrax.domain

import com.moltrax.relaytrax.domain.ports.KeyedHasher
import java.time.Instant

/**
 * Deterministic event identity derived from the source tuple.
 *
 * Repeated platform callbacks and multipart SMS parts resolve to one event. The input and
 * output are never logged.
 */
class EventIdentity(
    private val hasher: KeyedHasher,
) {
    fun sms(rawSender: String, receivedAt: Instant, subscriptionId: Int?): EventId {
        val canonical = buildString {
            append("sms")
            append('\u0000')
            append(rawSender)
            append('\u0000')
            append(receivedAt.toEpochMilli())
            append('\u0000')
            append(subscriptionId?.toString() ?: "-")
        }
        return EventId(hasher.hash(canonical).toLowerHex())
    }

    fun call(deviceId: DeviceId, callLogId: Long): EventId {
        val canonical = buildString {
            append("call")
            append('\u0000')
            append(deviceId.value)
            append('\u0000')
            append(callLogId)
        }
        return EventId(hasher.hash(canonical).toLowerHex())
    }
}

internal fun ByteArray.toLowerHex(): String {
    val digits = "0123456789abcdef"
    val output = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt() and 0xFF
        output.append(digits[value ushr 4])
        output.append(digits[value and 0x0F])
    }
    return output.toString()
}
