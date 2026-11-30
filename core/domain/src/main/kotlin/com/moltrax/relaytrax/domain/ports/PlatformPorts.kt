package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import kotlinx.coroutines.flow.Flow

/** Shows the persistent, truthful indicator while monitoring runs. */
interface NotificationController {
    /** Fails when the indicator cannot be shown; monitoring must then not start. */
    fun showActive(status: MonitoringStatus): Outcome<Unit>

    /** Idempotent. */
    fun clear(): Outcome<Unit>
}

/** Permission and notification state, rechecked on resume, service start and before dispatch. */
interface PermissionMonitor {
    fun observe(): Flow<CapabilitySnapshot>
}

/** One line of the diagnostics report. [value] is "unknown" when the platform does not say. */
data class DiagnosticItem(val label: String, val value: String)

data class DiagnosticReport(val items: List<DiagnosticItem>) {
    init {
        require(items.all { it.label.length in 1..64 && it.value.length in 1..128 }) {
            "diagnostic items must be bounded"
        }
    }
}

/**
 * Observable device facts for guidance only: the MIUI label from public build strings, battery
 * optimization and similar documented states. It reads no hidden properties and never claims a
 * guaranteed always-on state.
 */
interface MiuiDiagnostics {
    fun snapshot(): DiagnosticReport
}
