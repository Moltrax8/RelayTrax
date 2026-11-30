package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.SecretHandle

/**
 * Authenticated secret storage.
 *
 * Implementations never persist plaintext and never include the secret in a failure message.
 * Missing, invalidated and corrupted values are distinct typed failures.
 */
interface SecretVault {
    suspend fun put(alias: String, secret: Secret): Outcome<Unit>
    suspend fun read(alias: String): Outcome<SecretHandle>
    suspend fun remove(alias: String): Outcome<Unit>
}
