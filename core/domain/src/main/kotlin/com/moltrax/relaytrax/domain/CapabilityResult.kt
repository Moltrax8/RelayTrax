package com.moltrax.relaytrax.domain

/**
 * Evaluated readiness of a feature.
 *
 * Evaluation is fail-closed: a required capability that is missing or unknown can never
 * produce [Ready].
 */
sealed interface CapabilityResult {
    data object Ready : CapabilityResult
    data object Denied : CapabilityResult
    data object Unsupported : CapabilityResult
    data object Unknown : CapabilityResult
}
