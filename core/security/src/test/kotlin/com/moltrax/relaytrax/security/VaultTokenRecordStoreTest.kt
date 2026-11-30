package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.TokenRecord
import com.moltrax.relaytrax.domain.testing.TestSecretVault
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultTokenRecordStoreTest {

    private val vault = TestSecretVault()
    private val store = VaultTokenRecordStore(vault)
    private val token = "123456789:AAExampleSyntheticTokenValue-0123456"

    private fun record(generation: Long) = TokenRecord(
        TokenGeneration(generation),
        Instant.parse("2026-01-01T00:00:00Z"),
        Secret.copyOf(token.toByteArray()),
    )

    @Test
    fun nothingStoredReadsAsNoToken() = runTest {
        assertNull((store.read() as Outcome.Success).value)
    }

    @Test
    fun theTokenAndGenerationRoundTripTogether() = runTest {
        assertTrue(store.write(record(5)) is Outcome.Success)
        val read = (store.read() as Outcome.Success).value!!
        assertEquals(5L, read.generation.value)
        assertEquals(token, read.useToken { it.toString(Charsets.UTF_8) })
        read.close()
    }

    @Test
    fun aSecondWriteReplacesTheFirstAndClearRemovesIt() = runTest {
        store.write(record(1))
        store.write(record(2))
        assertEquals(2L, (store.read() as Outcome.Success).value!!.generation.value)
        assertTrue(store.clear() is Outcome.Success)
        assertNull((store.read() as Outcome.Success).value)
    }

    @Test
    fun aCorruptedValueIsAFailureNotAMissingToken() = runTest {
        vault.put(VaultTokenRecordStore.ALIAS, Secret.copyOf(byteArrayOf(9, 9, 9)))
        val result = store.read()
        assertEquals(FailureKind.SECRET_CORRUPTED, (result as Outcome.Failure).failure.kind)
    }
}
