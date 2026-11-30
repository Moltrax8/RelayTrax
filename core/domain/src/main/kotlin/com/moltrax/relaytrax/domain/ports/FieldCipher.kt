package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Outcome

/**
 * Authenticated field encryption.
 *
 * The envelope is `version || nonce || ciphertext` with AES-256-GCM and 12-byte nonce.
 * There is no plaintext fallback.
 */
interface FieldCipher {
    fun encrypt(plaintext: ByteArray, aad: FieldAad): Outcome<ByteArray>
    fun decrypt(ciphertext: ByteArray, aad: FieldAad): Outcome<ByteArray>
}
