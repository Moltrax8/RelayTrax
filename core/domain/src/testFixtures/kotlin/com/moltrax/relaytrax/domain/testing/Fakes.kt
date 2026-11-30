package com.moltrax.relaytrax.domain.testing

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.SecretHandle
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.DispatcherProvider
import com.moltrax.relaytrax.domain.ports.FieldCipher
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.KeyedHasher
import com.moltrax.relaytrax.domain.ports.MonotonicClock
import com.moltrax.relaytrax.domain.ports.SecretVault
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Deterministic wall clock for tests. */
class FixedClock(var instant: Instant = Instant.parse("2026-01-01T00:00:00Z")) : Clock {
    override fun now(): Instant = instant
}

/** Monotonic clock that only moves when the test advances it. */
class FakeMonotonicClock(var millis: Long = 0L) : MonotonicClock {
    override fun elapsedMillis(): Long = millis
}

/** Deterministic identifier source. */
class SequenceIdFactory(private val prefix: String = "id") : IdFactory {
    private val counter = AtomicLong(0)

    override fun next(): String = "$prefix-${counter.incrementAndGet()}"
}

/** Test dispatchers, unconfined by default so suspend calls complete inline. */
class TestDispatcherProvider(
    override val io: CoroutineDispatcher = Dispatchers.Unconfined,
    override val default: CoroutineDispatcher = Dispatchers.Unconfined,
    override val main: CoroutineDispatcher = Dispatchers.Unconfined,
) : DispatcherProvider

/** HMAC-SHA256 with a fixed test key. Never used in production. */
class TestKeyedHasher(
    private val key: ByteArray = ByteArray(32) { index -> (index + 1).toByte() },
) : KeyedHasher {
    override fun hash(value: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(value.toByteArray(Charsets.UTF_8))
    }
}

/**
 * AES-256-GCM field cipher with a fixed test key and the production envelope shape.
 * Test-only; production uses [com.moltrax.relaytrax.security.KeystoreFieldCipher].
 */
class TestFieldCipher(
    private val key: ByteArray = ByteArray(32) { index -> (index + 7).toByte() },
) : FieldCipher {
    private val random = SecureRandom()

    override fun encrypt(plaintext: ByteArray, aad: FieldAad): Outcome<ByteArray> = runCatching {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, nonce),
        )
        cipher.updateAAD(aadBytes(aad))
        val ciphertext = cipher.doFinal(plaintext)
        ByteArray(1 + nonce.size + ciphertext.size).also { envelope ->
            envelope[0] = VERSION
            nonce.copyInto(envelope, destinationOffset = 1)
            ciphertext.copyInto(envelope, destinationOffset = 1 + nonce.size)
        }
    }.fold(
        onSuccess = { Outcome.Success(it) },
        onFailure = { Outcome.Failure(Failure(FailureKind.SECRET_CORRUPTED, "Test encryption failed")) },
    )

    override fun decrypt(ciphertext: ByteArray, aad: FieldAad): Outcome<ByteArray> {
        if (ciphertext.size <= 1 + NONCE_BYTES || ciphertext[0] != VERSION) {
            return Outcome.Failure(Failure(FailureKind.SECRET_CORRUPTED, "Encrypted value is malformed"))
        }
        return runCatching {
            val nonce = ciphertext.copyOfRange(1, 1 + NONCE_BYTES)
            val body = ciphertext.copyOfRange(1 + NONCE_BYTES, ciphertext.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_BITS, nonce),
            )
            cipher.updateAAD(aadBytes(aad))
            cipher.doFinal(body)
        }.fold(
            onSuccess = { Outcome.Success(it) },
            onFailure = { Outcome.Failure(Failure(FailureKind.SECRET_CORRUPTED, "Encrypted value failed authentication")) },
        )
    }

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

    private companion object {
        const val VERSION: Byte = 1
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** In-memory vault for tests. Values are copied in and out. */
class TestSecretVault : SecretVault {
    private val values = mutableMapOf<String, ByteArray>()

    override suspend fun put(alias: String, secret: Secret): Outcome<Unit> = secret.use { bytes ->
        values[alias] = bytes.copyOf()
        Outcome.Success(Unit)
    }

    override suspend fun read(alias: String): Outcome<SecretHandle> {
        val bytes = values[alias]
            ?: return Outcome.Failure(Failure(FailureKind.NOT_FOUND, "No secret is stored"))
        return Outcome.Success(SecretHandle(Secret.copyOf(bytes)))
    }

    override suspend fun remove(alias: String): Outcome<Unit> {
        values.remove(alias)
        return Outcome.Success(Unit)
    }
}

/** In-process bus used by repository tests. */
class TestAuthorityChangeBus : AuthorityChangeBus {
    private val changes = MutableSharedFlow<AuthorityChange>(extraBufferCapacity = 64)

    override fun emit(change: AuthorityChange) {
        changes.tryEmit(change)
    }

    override fun observe(): Flow<AuthorityChange> = changes
}
