package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.Outcome

interface CallLogWatermarkStore {
    /** Null means not initialized. */
    suspend fun read(): CallLogWatermark?

    /** Monotonic max only: an older input is ignored and the stored value is returned. */
    suspend fun advance(next: CallLogWatermark): Outcome<CallLogWatermark>
}
