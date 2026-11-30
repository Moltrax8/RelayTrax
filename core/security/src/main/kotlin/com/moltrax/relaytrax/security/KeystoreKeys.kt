package com.moltrax.relaytrax.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.moltrax.relaytrax.domain.ports.KeyUnavailableException
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Presence marker for the Keystore keys.
 *
 * The marker distinguishes a fresh install (no key yet, creation allowed) from a lost or
 * invalidated key (marker present, key absent). In the second case encryption and lookup
 * fail closed instead of silently creating a new key that would orphan existing rows.
 * It is stored in `noBackupFilesDir`, so it is never restored from backup on another device.
 */
class KeystoreKeyMarker(context: Context, name: String) {
    private val file = File(context.applicationContext.noBackupFilesDir, name)

    init {
        require(name.startsWith(MARKER_PREFIX) && name.endsWith(".required")) {
            "Keystore marker names are internal"
        }
    }

    internal fun creationAllowed(): Boolean = !file.exists()

    internal fun recordCreated() {
        file.parentFile?.mkdirs()
        file.writeText("1")
    }

    /** Explicit local-reset support. */
    fun clear() {
        if (file.exists()) {
            file.delete()
        }
    }

    private companion object {
        const val MARKER_PREFIX = "keystore-"
    }
}

/**
 * Android Keystore key access.
 *
 * Encryption keys are created on demand for writes. A read never creates a replacement key,
 * so a deleted or invalidated key surfaces as a typed unavailability instead of silently
 * making old ciphertext unreadable.
 */
internal object KeystoreKeys {
    const val FIELD_KEY_ALIAS: String = "relaytrax.field.aes.v1"
    const val LOOKUP_KEY_ALIAS: String = "relaytrax.lookup.hmac.v1"

    private const val PROVIDER = "AndroidKeyStore"

    fun getOrCreateFieldKey(marker: KeystoreKeyMarker?): SecretKey {
        existing(FIELD_KEY_ALIAS)?.let { return it }
        if (marker != null && !marker.creationAllowed()) {
            throw KeyUnavailableException("Field key is unavailable")
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                FIELD_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey().also { marker?.recordCreated() }
    }

    fun getExistingFieldKey(): SecretKey? = existing(FIELD_KEY_ALIAS)

    fun getOrCreateLookupKey(marker: KeystoreKeyMarker?): SecretKey {
        existing(LOOKUP_KEY_ALIAS)?.let { return it }
        if (marker != null && !marker.creationAllowed()) {
            throw KeyUnavailableException("Lookup key is unavailable")
        }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
            PROVIDER,
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                LOOKUP_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
            )
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build(),
        )
        return generator.generateKey().also { marker?.recordCreated() }
    }

    fun delete(alias: String) {
        val keyStore = load()
        if (keyStore.containsAlias(alias)) {
            keyStore.deleteEntry(alias)
        }
    }

    private fun existing(alias: String): SecretKey? {
        val entry = load().getEntry(alias, null)
        return (entry as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun load(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
}
