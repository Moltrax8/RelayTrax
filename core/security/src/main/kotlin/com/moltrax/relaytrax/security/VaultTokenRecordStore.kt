package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenRecord
import com.moltrax.relaytrax.domain.ports.SecretVault
import com.moltrax.relaytrax.domain.ports.TokenRecordStore

/**
 * Stores the token record as a single vault value, so the token and its generation are
 * written, read and removed together.
 */
class VaultTokenRecordStore(
    private val vault: SecretVault,
) : TokenRecordStore {

    override suspend fun read(): Outcome<TokenRecord?> {
        val handle = when (val read = vault.read(ALIAS)) {
            is Outcome.Failure ->
                return if (read.failure.kind == FailureKind.NOT_FOUND) Outcome.Success(null) else read
            is Outcome.Success -> read.value
        }
        val decoded = try {
            handle.use { secret -> secret.use { bytes -> TokenRecordCodec.decode(bytes) } }
        } finally {
            handle.close()
        }
        return when (decoded) {
            is Outcome.Failure -> decoded
            is Outcome.Success -> Outcome.Success(decoded.value)
        }
    }

    override suspend fun write(record: TokenRecord): Outcome<Unit> {
        val encoded = TokenRecordCodec.encode(record)
        val secret = Secret.copyOf(encoded)
        encoded.fill(0)
        return try {
            vault.put(ALIAS, secret)
        } finally {
            secret.close()
        }
    }

    override suspend fun clear(): Outcome<Unit> = vault.remove(ALIAS)

    companion object {
        const val ALIAS: String = "telegram.token.record.v1"
    }
}
