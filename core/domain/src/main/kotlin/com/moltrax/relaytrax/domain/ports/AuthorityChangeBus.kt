package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.AuthorityChange
import kotlinx.coroutines.flow.Flow

/** In-process invalidation signal. Startup reconciliation covers process death. */
interface AuthorityChangeBus {
    fun emit(change: AuthorityChange)
    fun observe(): Flow<AuthorityChange>
}
