package com.moltrax.relaytrax.domain.ports

/**
 * Keyed HMAC-SHA256 for equality lookup and uniqueness.
 *
 * Never use an unkeyed hash for a phone number or chat identity. The key is separate from
 * the field-encryption key. Key loss makes encrypted rules and recipients unusable.
 */
interface KeyedHasher {
    fun hash(value: String): ByteArray
}

/** Raised when the Keystore-backed lookup key is missing, invalidated or unusable. */
class KeyUnavailableException(message: String) : Exception(message)
