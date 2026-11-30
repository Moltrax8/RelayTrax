package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.TokenRecord

/**
 * Sends a typed [SafeNotice]. Text is built only by the domain `NoticeFormatter`, and the
 * transport refuses a destination whose expected token generation is stale.
 */
interface NotificationTransport {
    suspend fun send(notice: SafeNotice, destination: ApprovedDestination): SendOutcome
}

/** Generation only; the token itself is never exposed through this port. */
interface TokenAuthority {
    /** Returns generation 0 when no token exists. */
    suspend fun currentGeneration(): Outcome<TokenGeneration>
}

/**
 * Persists the token record as one authenticated value, so the token and its generation can
 * never be split. Implemented over the secret vault in `:core:security`.
 */
interface TokenRecordStore {
    /** `Success(null)` means no token has been stored. */
    suspend fun read(): Outcome<TokenRecord?>
    suspend fun write(record: TokenRecord): Outcome<Unit>
    suspend fun clear(): Outcome<Unit>
}
