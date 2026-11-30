package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Outcome

/**
 * Explicit local reset for key loss or migration failure.
 *
 * It is never automatic and never falls back to plaintext. The UI must obtain an explicit
 * typed confirmation before calling it.
 */
interface LocalResetUseCase {
    suspend fun resetAll(): Outcome<Unit>
}
