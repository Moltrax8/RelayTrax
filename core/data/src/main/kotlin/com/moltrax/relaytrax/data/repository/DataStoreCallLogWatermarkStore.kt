package com.moltrax.relaytrax.data.repository

import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.CallLogWatermarkStore
import com.moltrax.relaytrax.domain.ports.SettingsStore

/**
 * Adapter over the settings watermark fields. It keeps no second copy: the id and date live
 * only in `Settings`, and `advance` is one atomic settings update, so concurrent observers
 * cannot move either value backwards.
 */
class DataStoreCallLogWatermarkStore(
    private val settings: SettingsStore,
) : CallLogWatermarkStore {

    override suspend fun read(): CallLogWatermark? {
        val current = settings.get()
        val id = current.lastCallLogId ?: return null
        val date = current.lastCallLogDate ?: return null
        return CallLogWatermark(id, date)
    }

    override suspend fun advance(next: CallLogWatermark): Outcome<CallLogWatermark> {
        var stored = next
        val result = settings.update { current ->
            val id = current.lastCallLogId
            val date = current.lastCallLogDate
            val merged = if (id == null || date == null) {
                next
            } else {
                CallLogWatermark(maxOf(id, next.lastId), maxOf(date, next.lastDate))
            }
            stored = merged
            Outcome.Success(current.copy(lastCallLogId = merged.lastId, lastCallLogDate = merged.lastDate))
        }
        return when (result) {
            is Outcome.Failure -> result
            is Outcome.Success -> Outcome.Success(stored)
        }
    }
}
