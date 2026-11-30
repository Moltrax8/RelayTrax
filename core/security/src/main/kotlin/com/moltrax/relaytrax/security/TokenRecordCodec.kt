package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.TokenRecord
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant

/**
 * Versioned token envelope: `0x01 || generation(8) || replacedAtEpochMillis(8) || tokenUtf8`.
 *
 * The token and its generation are always written as one vault value.
 */
object TokenRecordCodec {
    private const val VERSION: Byte = 1
    private const val HEADER_BYTES = 17

    fun encode(record: TokenRecord): ByteArray = record.useToken { token ->
        ByteBuffer.allocate(HEADER_BYTES + token.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(VERSION)
            .putLong(record.generation.value)
            .putLong(record.replacedAt.toEpochMilli())
            .put(token)
            .array()
    }

    fun decode(bytes: ByteArray): Outcome<TokenRecord> {
        if (bytes.size < HEADER_BYTES || bytes[0] != VERSION) {
            return corrupted()
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buffer.get()
        val generation = buffer.long
        val replacedAt = buffer.long
        val tokenLength = buffer.remaining()
        if (generation < 1 ||
            replacedAt < 0 ||
            tokenLength !in Limits.TELEGRAM_TOKEN_MIN..Limits.TELEGRAM_TOKEN_MAX
        ) {
            return corrupted()
        }
        val token = ByteArray(tokenLength)
        buffer.get(token)
        return try {
            Outcome.Success(
                TokenRecord(
                    generation = TokenGeneration(generation),
                    replacedAt = Instant.ofEpochMilli(replacedAt),
                    token = Secret.copyOf(token),
                ),
            )
        } finally {
            token.fill(0)
        }
    }

    private fun corrupted(): Outcome.Failure = Outcome.Failure(
        Failure(FailureKind.SECRET_CORRUPTED, "Token record is corrupted"),
    )
}
