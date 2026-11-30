package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState

enum class FeatureHealth { HEALTHY, BLOCKED }

/**
 * Turns per-feature health into the one state the app reports.
 *
 * `ACTIVE` when every enabled feature is healthy, `DEGRADED` when at least one is healthy and at
 * least one is blocked or delayed, and `BLOCKED` when none is healthy. No enabled feature at all is
 * `BLOCKED`: there is nothing to monitor, and the app never labels that as active.
 */
object MonitoringHealth {

    fun state(enabled: Map<Feature, FeatureHealth>): MonitoringState {
        if (enabled.isEmpty()) return MonitoringState.BLOCKED
        val healthy = enabled.values.count { it == FeatureHealth.HEALTHY }
        return when {
            healthy == enabled.size -> MonitoringState.ACTIVE
            healthy == 0 -> MonitoringState.BLOCKED
            else -> MonitoringState.DEGRADED
        }
    }
}
