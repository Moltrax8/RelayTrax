package com.moltrax.relaytrax.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.ports.KeyUnavailableException
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android Keystore coverage. These tests require a connected device or emulator; they
 * are intentionally not replaced with a software keystore in production code.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreSecurityTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val cipher = KeystoreFieldCipher()
    private val lookupMarker = KeystoreKeyMarker(context, "keystore-test-lookup.required")
    private val hasher = KeystoreKeyedHasher(lookupMarker)
    private val vault = KeystoreVault(context, cipher)
    private val aad = FieldAad("test.field", "test_table", "row-1")

    @Before
    fun cleanBefore() {
        KeystoreKeys.delete(KeystoreKeys.FIELD_KEY_ALIAS)
        KeystoreKeys.delete(KeystoreKeys.LOOKUP_KEY_ALIAS)
        KeystoreKeyMarker(context, "keystore-test-field.required").clear()
        lookupMarker.clear()
        vaultDirectory().deleteRecursively()
    }

    @After
    fun cleanAfter() {
        KeystoreKeys.delete(KeystoreKeys.FIELD_KEY_ALIAS)
        KeystoreKeys.delete(KeystoreKeys.LOOKUP_KEY_ALIAS)
        KeystoreKeyMarker(context, "keystore-test-field.required").clear()
        lookupMarker.clear()
        vaultDirectory().deleteRecursively()
    }

    @Test
    fun fieldCipherRoundTripsAndBindsAssociatedData() {
        val plaintext = "sensitive-value".toByteArray()
        val encrypted = cipher.encrypt(plaintext, aad) as Outcome.Success
        assertFalse(encrypted.value.contentEquals(plaintext))
        assertEquals(1, encrypted.value[0].toInt())
        assertEquals(29, encrypted.value.size - plaintext.size)

        val decrypted = cipher.decrypt(encrypted.value, aad) as Outcome.Success
        assertArrayEquals(plaintext, decrypted.value)

        val wrongRow = cipher.decrypt(
            encrypted.value,
            FieldAad("test.field", "test_table", "row-2"),
        )
        assertEquals(FailureKind.SECRET_CORRUPTED, (wrongRow as Outcome.Failure).failure.kind)

        val tampered = encrypted.value.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        val corrupted = cipher.decrypt(tampered, aad)
        assertEquals(FailureKind.SECRET_CORRUPTED, (corrupted as Outcome.Failure).failure.kind)
    }

    @Test
    fun missingOrDeletedFieldKeyFailsClosedWithoutPlaintextFallback() {
        val encrypted = cipher.encrypt("value".toByteArray(), aad) as Outcome.Success
        cipher.deleteKey()

        val result = cipher.decrypt(encrypted.value, aad)
        assertEquals(FailureKind.SECRET_UNAVAILABLE, (result as Outcome.Failure).failure.kind)
    }

    @Test
    fun presenceMarkerPreventsSilentKeyRecreationAfterKeyLoss() {
        val marker = KeystoreKeyMarker(context, "keystore-test-field.required")
        marker.clear()
        val markedCipher = KeystoreFieldCipher(marker)
        val encrypted = markedCipher.encrypt("value".toByteArray(), aad) as Outcome.Success

        KeystoreKeys.delete(KeystoreKeys.FIELD_KEY_ALIAS)

        val reEncrypt = markedCipher.encrypt("value".toByteArray(), aad)
        assertEquals(FailureKind.SECRET_UNAVAILABLE, (reEncrypt as Outcome.Failure).failure.kind)
        val decrypt = markedCipher.decrypt(encrypted.value, aad)
        assertEquals(FailureKind.SECRET_UNAVAILABLE, (decrypt as Outcome.Failure).failure.kind)

        marker.clear()
        assertTrue(markedCipher.encrypt("value".toByteArray(), aad) is Outcome.Success)
        marker.clear()
    }

    @Test
    fun keyedHasherIsDeterministicAndFailsTypedWhenTheKeyIsLost() {
        val first = hasher.hash("+15551234567")
        val second = hasher.hash("+15551234567")
        val other = hasher.hash("+15559876543")
        assertArrayEquals(first, second)
        assertFalse(first.contentEquals(other))
        assertEquals(32, first.size)

        hasher.deleteKey()
        assertThrows(KeyUnavailableException::class.java) {
            hasher.hash("+15551234567")
        }
    }

    @Test
    fun vaultRoundTripsRemovesAndRejectsTampering() = runBlocking {
        val alias = "telegram.token"
        val secret = Secret.copyOf("token-material".toByteArray())
        assertTrue(vault.put(alias, secret) is Outcome.Success)
        secret.close()

        val handle = vault.read(alias) as Outcome.Success
        handle.value.use { stored ->
            stored.use { bytes -> assertArrayEquals("token-material".toByteArray(), bytes) }
        }
        handle.value.close()

        val missing = vault.read("missing.alias")
        assertEquals(FailureKind.NOT_FOUND, (missing as Outcome.Failure).failure.kind)

        val file = File(vaultDirectory(), alias)
        assertTrue(file.isFile)
        val tampered = file.readBytes()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        file.writeBytes(tampered)
        val corrupted = vault.read(alias)
        assertEquals(FailureKind.SECRET_CORRUPTED, (corrupted as Outcome.Failure).failure.kind)

        assertTrue(vault.remove(alias) is Outcome.Success)
        assertFalse(file.exists())
    }

    private fun vaultDirectory(): File = File(context.noBackupFilesDir, "relaytrax-vault")
}
