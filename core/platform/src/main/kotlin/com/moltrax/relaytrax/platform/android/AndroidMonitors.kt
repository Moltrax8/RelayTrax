package com.moltrax.relaytrax.platform.android

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.ports.DiagnosticItem
import com.moltrax.relaytrax.domain.ports.DiagnosticReport
import com.moltrax.relaytrax.domain.ports.MiuiDiagnostics
import com.moltrax.relaytrax.domain.ports.PermissionMonitor
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.platform.MiuiLabel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * Re-reads permissions and notification state whenever [refresh] is called (on resume, on service
 * start and before dispatch) and once on subscription. It never caches a stale "ready".
 */
class AndroidPermissionMonitor(private val probe: PermissionProbe) : PermissionMonitor {

    private val triggers = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override fun observe(): Flow<CapabilitySnapshot> =
        triggers.onStart { emit(Unit) }.map { probe.snapshot() }

    fun refresh() {
        triggers.tryEmit(Unit)
    }
}

/**
 * Facts the platform documents and lets any app read. Anything it does not expose, notably the
 * MIUI autostart switch, is reported as unknown rather than guessed, and nothing here claims the
 * app is guaranteed to keep running.
 */
class AndroidMiuiDiagnostics(context: Context) : MiuiDiagnostics {

    private val appContext = context.applicationContext

    override fun snapshot(): DiagnosticReport {
        val power = appContext.getSystemService(PowerManager::class.java)
        val activity = appContext.getSystemService(ActivityManager::class.java)
        val miui = MiuiLabel.fromBuildStrings(Build.DISPLAY, Build.FINGERPRINT, Build.VERSION.INCREMENTAL)
        return DiagnosticReport(
            listOf(
                DiagnosticItem("Android", "API ${Build.VERSION.SDK_INT}"),
                DiagnosticItem("Device", "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(128).ifBlank { "unknown" }),
                DiagnosticItem("MIUI", miui ?: "not reported by build strings"),
                DiagnosticItem(
                    "Battery optimization",
                    when (power?.isIgnoringBatteryOptimizations(appContext.packageName)) {
                        true -> "not restricted for this app"
                        false -> "restricted for this app"
                        null -> "unknown"
                    },
                ),
                DiagnosticItem(
                    "Background restriction",
                    when (activity?.isBackgroundRestricted) {
                        true -> "restricted by the user"
                        false -> "not restricted"
                        null -> "unknown"
                    },
                ),
                DiagnosticItem(
                    "Notifications",
                    if (NotificationManagerCompat.from(appContext).areNotificationsEnabled()) "allowed" else "blocked",
                ),
                DiagnosticItem("Autostart", "unknown: the system does not expose this setting"),
            ),
        )
    }
}
