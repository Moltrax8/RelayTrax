package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.TokenRecord
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenRecordCodecTest {

    private val now = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun `round trip keeps generation and timestamp with the token`() {
        val record = TokenRecord(
            generation = TokenGeneration(7),
            replacedAt = now,
            token = Secret.copyOf("123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZ".toByteArray()),
        )
        val encoded = TokenRecordCodec.encode(record)

        val decoded = TokenRecordCodec.decode(encoded) as Outcome.Success
        assertEquals(TokenGeneration(7), decoded.value.generation)
        assertEquals(now, decoded.value.replacedAt)
        decoded.value.useToken { token ->
            assertArrayEquals(
                "123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZ".toByteArray(),
                token,
            )
        }
        decoded.value.close()
        record.close()
    }

    @Test
    fun `malformed and truncated records fail closed`() {
        assertEquals(
            FailureKind.SECRET_CORRUPTED,
            (TokenRecordCodec.decode(byteArrayOf()) as Outcome.Failure).failure.kind,
        )
        assertEquals(
            FailureKind.SECRET_CORRUPTED,
            (TokenRecordCodec.decode(ByteArray(40).also { it[0] = 2 }) as Outcome.Failure)
                .failure.kind,
        )
        val valid = TokenRecordCodec.encode(
            TokenRecord(
                generation = TokenGeneration(1),
                replacedAt = now,
                token = Secret.copyOf("123456789:ABCDEFGHIJKLMNOPQRSTUVWXYZ".toByteArray()),
            ),
        )
        assertEquals(
            FailureKind.SECRET_CORRUPTED,
            (TokenRecordCodec.decode(valid.copyOf(10)) as Outcome.Failure).failure.kind,
        )
        assertEquals(
            FailureKind.SECRET_CORRUPTED,
            (TokenRecordCodec.decode(valid.copyOf(16)) as Outcome.Failure).failure.kind,
        )
    }

    @Test
    fun `generation zero and oversized tokens are rejected`() {
        val zeroGeneration = ByteArray(17 + 40)
        zeroGeneration[0] = 1
        // generation = 0, replacedAt = 0, token length = 40
        assertEquals(
            FailureKind.SECRET_CORRUPTED,
            (TokenRecordCodec.decode(zeroGeneration) as Outcome.Failure).failure.kind,
        )

        val oversized = ByteArray(17 + 300) { 1 }
        oversized[0] = 1
        oversized[8] = 1
        for (index in 9..16) oversized[index] = 0
        assertTrue(TokenRecordCodec.decode(oversized) is Outcome.Failure)
    }
}
