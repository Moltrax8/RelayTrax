package com.moltrax.relaytrax.platform.source

import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.DeviceId

/**
 * What a received SMS tells us, and nothing more. There is no field for the message text: the
 * adapters in this package never read it.
 */
data class SmsEnvelope(
    val rawSender: String,
    val receivedAtMillis: Long,
    val subscriptionId: Int?,
)

/** One row of the call log, limited to the columns the call summary may use. */
data class CallLogRow(
    val id: Long,
    val type: Int,
    val number: String?,
    val dateMillis: Long,
    val durationSeconds: Long?,
    val cachedName: String?,
)

/** Reads the call log. Never reads rows at or below the id it is given, so history is never imported. */
interface CallLogReader {
    /** The newest row now, or `(0, EPOCH)` when the log is empty. */
    suspend fun currentMax(): CallLogWatermark

    /** Rows with an id above [afterId], oldest first, at most [limit]. */
    suspend fun rowsAfter(afterId: Long, limit: Int): List<CallLogRow>
}

/** Tells the call source when the call log changed. The Android version is a content observer. */
interface CallLogChangeSource {
    /** Starts listening; closing the result stops it. */
    fun register(onChange: () -> Unit): AutoCloseable
}

data class SimInfo(val label: String?, val region: String?)

fun interface SimInfoProvider {
    /** Unknown values are null; a missing permission is never an error here. */
    fun info(subscriptionId: Int?): SimInfo
}

/** The identity stamped on every event. */
data class DeviceIdentity(val id: DeviceId, val label: String)
