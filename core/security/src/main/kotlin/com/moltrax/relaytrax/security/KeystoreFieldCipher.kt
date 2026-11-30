package com.moltrax.relaytrax.security

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.FieldCipher
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException

/**
 * AES-256-GCM field cipher backed by the Android Keystore.
 *
 * Envelope: `version(1) || nonce(12) || ciphertext`. AAD binds the alias, table and row id.
 */
class KeystoreFieldCipher(
    private val marker: KeystoreKeyMarker? = null,
) : FieldCipher {


    override fun encrypt(plaintext: ByteArray, aad: FieldAad): Outcome<ByteArray> = try {
        val key = KeystoreKeys.getOrCreateFieldKey(marker)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The Keystore requires a randomized, provider-generated IV for encryption.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val nonce = cipher.iv
        check(nonce.size == NONCE_BYTES) { "Unexpected GCM nonce length" }
        cipher.updateAAD(aadBytes(aad))
        val body = cipher.doFinal(plaintext)
        Outcome.Success(
            ByteArray(1 + nonce.size + body.size).also { envelope ->
                envelope[0] = VERSION
                nonce.copyInto(envelope, destinationOffset = 1)
                body.copyInto(envelope, destinationOffset = 1 + nonce.size)
            },
        )
    } catch (error: com.moltrax.relaytrax.domain.ports.KeyUnavailableException) {
        unavailable()
    } catch (error: KeyPermanentlyInvalidatedException) {
        unavailable()
    } catch (error: UnrecoverableKeyException) {
        unavailable()
    } catch (error: KeyStoreException) {
        unavailable()
    } catch (error: GeneralSecurityException) {
        Outcome.Failure(Failure(FailureKind.SECRET_CORRUPTED, "Encryption failed"))
    }

    override fun decrypt(ciphertext: ByteArray, aad: FieldAad): Outcome<ByteArray> {
        if (ciphertext.size <= 1 + NONCE_BYTES || ciphertext[0] != VERSION) {
            return corrupted()
        }
        val key = KeystoreKeys.getExistingFieldKey() ?: return unavailable()
        return try {
            val nonce = ciphertext.copyOfRange(1, 1 + NONCE_BYTES)
            val body = ciphertext.copyOfRange(1 + NONCE_BYTES, ciphertext.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, gcmSpec(nonce))
            cipher.updateAAD(aadBytes(aad))
            Outcome.Success(cipher.doFinal(body))
        } catch (error: KeyPermanentlyInvalidatedException) {
            unavailable()
        } catch (error: AEADBadTagException) {
            corrupted()
        } catch (error: UnrecoverableKeyException) {
            unavailable()
        } catch (error: KeyStoreException) {
            unavailable()
        } catch (error: GeneralSecurityException) {
            corrupted()
        } catch (error: IllegalArgumentException) {
            corrupted()
        }
    }

    /** Explicit local-reset support; never called during a normal read. */
    fun deleteKey() {
        KeystoreKeys.delete(KeystoreKeys.FIELD_KEY_ALIAS)
    }

    private fun gcmSpec(nonce: ByteArray): AlgorithmParameterSpec =
        GCMParameterSpec(TAG_BITS, nonce)

    private fun aadBytes(aad: FieldAad): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeField(aad.alias)
            output.writeField(aad.table)
            output.writeField(aad.rowId)
        }
    }.toByteArray()

    private fun DataOutputStream.writeField(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }

    private fun unavailable(): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.SECRET_UNAVAILABLE, "Encryption key is unavailable"))

    private fun corrupted(): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.SECRET_CORRUPTED, "Encrypted value is corrupted"))

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}
