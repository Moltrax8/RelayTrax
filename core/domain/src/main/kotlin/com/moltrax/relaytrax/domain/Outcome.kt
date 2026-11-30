package com.moltrax.relaytrax.domain

/**
 * Typed result for operations that can fail without throwing.
 *
 * Coroutine cancellation is propagated by the caller and is never converted into
 * [Failure].
 */
sealed interface Outcome<out T> {
    data class Success<T>(val value: T) : Outcome<T>
    data class Failure(
        val failure: com.moltrax.relaytrax.domain.Failure,
    ) : Outcome<Nothing>
}
