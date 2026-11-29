package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator

/**
 * Reads current platform permission and notification state.
 *
 * Implementations use only standard platform APIs. A missing or unobservable capability is
 * reported as unknown, never guessed as ready.
 */
interface PermissionProbe {
    fun snapshot(): CapabilitySnapshot

    /** Pure feature-to-capability map. Optional capabilities are not part of this set. */
    fun requiredFor(feature: Feature): Set<PermissionKind> =
        CapabilityEvaluator.requiredFor(feature)
}
