package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.InsertResult
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice

interface EventRepository {
    suspend fun insertIfAbsent(notice: SafeNotice): Outcome<InsertResult>
}
