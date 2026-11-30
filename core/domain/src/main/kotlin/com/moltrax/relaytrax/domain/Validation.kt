package com.moltrax.relaytrax.domain

/**
 * Shared, deterministic text validation used by domain value objects and stores.
 *
 * These helpers never echo the rejected value. They are intentionally small and free of
 * Android types.
 */
object Validation {

    fun hasControlCharacters(value: String): Boolean =
        value.any { it.isISOControl() }

    fun requireBounded(value: String, min: Int, max: Int, field: String) {
        require(value.length in min..max) { "$field must contain $min..$max characters" }
        require(!hasControlCharacters(value)) { "$field must not contain control characters" }
    }

    fun isSafeToken(value: String, maxLength: Int): Boolean =
        value.length in 1..maxLength && value.all { character ->
            character.isLetterOrDigit() || character in "-_.:"
        }

    fun requireSafeToken(value: String, maxLength: Int, field: String) {
        require(isSafeToken(value, maxLength)) {
            "$field must contain 1..$maxLength safe characters"
        }
    }

    fun isIsoRegion(value: String): Boolean =
        value.length == 2 && value.all { it in 'A'..'Z' }

    fun isSimScope(value: String): Boolean =
        value == "*" || (value.length in 1..10 && value.all { it in '0'..'9' })
}
