package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.UpdateHistoryItem

interface UpdateHistoryStore {
    suspend fun record(item: UpdateHistoryItem): Outcome<Unit>
    suspend fun recent(limit: Int): List<UpdateHistoryItem>
}
