package com.moltrax.relaytrax.domain

import java.time.Instant

/**
 * Point-in-time capability state reported by the platform probe.
 *
 * A permission absent from [permissions] is not treated as ready. [notificationReady] is
 * independent of the feature map because notification visibility is a monitoring gate, not
 * an SMS or call-collection gate.
 */
data class CapabilitySnapshot(
    val permissions: Map<PermissionKind, CapabilityStatus>,
    val notificationReady: Boolean,
    val capturedAt: Instant,
)
