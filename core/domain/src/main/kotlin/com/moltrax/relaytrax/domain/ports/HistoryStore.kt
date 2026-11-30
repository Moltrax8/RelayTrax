package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Cursor
import com.moltrax.relaytrax.domain.HistoryFilter
import com.moltrax.relaytrax.domain.HistoryItem
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Page
import kotlinx.coroutines.flow.Flow
import java.time.Instant

interface HistoryStore {
    suspend fun page(filter: HistoryFilter, cursor: Cursor?, limit: Int): Page<HistoryItem>
    fun observeStats(): Flow<LocalStats>
    suspend fun clearTerminal(before: Instant): Outcome<Int>
}
