package com.moltrax.relaytrax.domain

import java.time.Instant

/**
 * In-memory secret bytes.
 *
 * The secret never prints its content. [close] performs a best-effort zeroization of the
 * backing array; the JVM gives no hard guarantee that no copy exists elsewhere.
 */
class Secret private constructor(
    private val bytes: ByteArray,
) : AutoCloseable {

    private var closed: Boolean = false

    fun <T> use(block: (ByteArray) -> T): T {
        check(!closed) { "secret is closed" }
        return block(bytes)
    }

    override fun close() {
        if (!closed) {
            closed = true
            bytes.fill(0)
        }
    }

    override fun toString(): String = "Secret(redacted)"

    companion object {
        fun copyOf(bytes: ByteArray): Secret = Secret(bytes.copyOf())
    }
}

/** Scoped access to a vault value. Closing the handle closes the underlying [Secret]. */
class SecretHandle(
    private val secret: Secret,
) : AutoCloseable {

    private var closed: Boolean = false

    fun <T> use(block: (Secret) -> T): T {
        check(!closed) { "secret handle is closed" }
        return block(secret)
    }

    override fun close() {
        if (!closed) {
            closed = true
            secret.close()
        }
    }

    override fun toString(): String = "SecretHandle(redacted)"
}

/**
 * Authenticated Telegram token record. The generation is stored in the same vault value as
 * the token so they can never be split across stores.
 */
class TokenRecord(
    val generation: TokenGeneration,
    val replacedAt: Instant,
    private val token: Secret,
) : AutoCloseable {

    init {
        require(generation.value >= 1) { "token generation starts at 1" }
    }

    fun <T> useToken(block: (ByteArray) -> T): T = token.use(block)

    override fun close() {
        token.close()
    }

    override fun toString(): String = "TokenRecord(redacted)"
}
