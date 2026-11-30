package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.InsertResult
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice

interface EventRepository {
    suspend fun insertIfAbsent(notice: SafeNotice): Outcome<InsertResult>

    /** Reads a stored notice back for dispatch; a missing or undecryptable event is a failure. */
    suspend fun get(id: com.moltrax.relaytrax.domain.EventId): Outcome<SafeNotice>
}
