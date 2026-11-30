package com.moltrax.relaytrax.security

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.moltrax.relaytrax.domain.ports.KeyUnavailableException
import com.moltrax.relaytrax.domain.ports.KeyedHasher
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.Mac

/**
 * HMAC-SHA256 equality lookup backed by a separate Android Keystore key.
 *
 * The key is never exported. A missing or invalidated key raises
 * [KeyUnavailableException]; it is never replaced silently once the presence marker exists.
 */
class KeystoreKeyedHasher(
    private val marker: KeystoreKeyMarker? = null,
) : KeyedHasher {

    override fun hash(value: String): ByteArray {
        val key = try {
            KeystoreKeys.getOrCreateLookupKey(marker)
        } catch (error: KeyUnavailableException) {
            throw error
        } catch (error: GeneralSecurityException) {
            throw KeyUnavailableException("Lookup key is unavailable")
        }
        return try {
            val mac = Mac.getInstance(ALGORITHM)
            mac.init(key)
            mac.doFinal(value.toByteArray(Charsets.UTF_8))
        } catch (error: KeyPermanentlyInvalidatedException) {
            throw KeyUnavailableException("Lookup key is unavailable")
        } catch (error: UnrecoverableKeyException) {
            throw KeyUnavailableException("Lookup key is unavailable")
        } catch (error: KeyStoreException) {
            throw KeyUnavailableException("Lookup key is unavailable")
        } catch (error: GeneralSecurityException) {
            throw KeyUnavailableException("Lookup key is unavailable")
        }
    }

    /** Explicit local-reset support. */
    fun deleteKey() {
        KeystoreKeys.delete(KeystoreKeys.LOOKUP_KEY_ALIAS)
    }

    private companion object {
        const val ALGORITHM = "HmacSHA256"
    }
}
