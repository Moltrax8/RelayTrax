package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.TokenRecord
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.TokenAuthority
import com.moltrax.relaytrax.domain.ports.TokenRecordStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the bot token. A replacement is validated against Telegram first and committed as one
 * vault value with its new generation; any failure leaves the previous token untouched.
 */
class TokenManager(
    private val store: TokenRecordStore,
    private val client: BotApiClient,
    private val authorityChanges: AuthorityChangeBus,
    private val settings: SettingsStore,
    private val clock: Clock,
) : TokenAuthority {

    private val mutex = Mutex()

    override suspend fun currentGeneration(): Outcome<TokenGeneration> =
        when (val read = store.read()) {
            is Outcome.Failure -> read
            is Outcome.Success -> {
                val record = read.value
                val generation = record?.generation ?: TokenGeneration(0)
                record?.close()
                Outcome.Success(generation)
            }
        }

    /** A fresh record each call; the caller must close it. */
    suspend fun current(): Outcome<TokenRecord> =
        when (val read = store.read()) {
            is Outcome.Failure -> read
            is Outcome.Success -> read.value?.let { Outcome.Success(it) }
                ?: Outcome.Failure(Failure(FailureKind.NOT_FOUND, "No bot token is set"))
        }

    suspend fun replaceAfterValidation(
        secret: Secret,
        expectedGeneration: TokenGeneration,
    ): Outcome<TokenGeneration> = mutex.withLock {
        if (!secret.use(::looksLikeToken)) {
            return Outcome.Failure(Failure(FailureKind.VALIDATION, "That does not look like a bot token"))
        }

        val existing = when (val read = store.read()) {
            is Outcome.Failure -> return read
            is Outcome.Success -> read.value
        }
        val currentGeneration = existing?.generation ?: TokenGeneration(0)
        existing?.close()
        if (currentGeneration != expectedGeneration) {
            return Outcome.Failure(Failure(FailureKind.CONFLICT, "The token changed; reopen this screen"))
        }

        val identity = when (val validated = client.validateIdentity(secret)) {
            is Outcome.Failure -> return validated
            is Outcome.Success -> validated.value
        }

        val next = TokenGeneration(currentGeneration.value + 1)
        val record = TokenRecord(next, clock.now(), secret.use { Secret.copyOf(it) })
        val written = try {
            store.write(record)
        } finally {
            record.close()
        }
        if (written is Outcome.Failure) return written

        // Non-secret metadata is best effort: the token and generation are already committed.
        settings.update { current ->
            Outcome.Success(current.copy(botId = identity.botId, botUsername = identity.username))
        }
        authorityChanges.emit(AuthorityChange.TokenReplaced(currentGeneration, next))
        Outcome.Success(next)
    }

    private fun looksLikeToken(bytes: ByteArray): Boolean =
        bytes.size in Limits.TELEGRAM_TOKEN_MIN..Limits.TELEGRAM_TOKEN_MAX &&
            bytes.all { it.toInt().toChar().let { c -> c.isLetterOrDigit() || c == ':' || c == '_' || c == '-' } } &&
            bytes.contains(':'.code.toByte())
}
