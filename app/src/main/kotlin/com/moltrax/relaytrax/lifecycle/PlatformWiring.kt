package com.moltrax.relaytrax.lifecycle

import android.os.Build
import com.moltrax.relaytrax.di.AppContainer
import com.moltrax.relaytrax.di.StartupState
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.policy.BootDecision
import com.moltrax.relaytrax.domain.policy.BootPolicy
import com.moltrax.relaytrax.domain.policy.ReadinessPolicy
import com.moltrax.relaytrax.platform.android.PlatformEntryPoints
import com.moltrax.relaytrax.platform.monitoring.AndroidMonitoringController
import com.moltrax.relaytrax.platform.source.CallLogReader
import com.moltrax.relaytrax.platform.source.PlatformNoticeHub
import kotlinx.coroutines.flow.first

/** The pieces that exist only once local data is open. */
class MonitoringServices(
    val hub: PlatformNoticeHub,
    val controller: AndroidMonitoringController,
    val composition: MonitoringComposition,
    val diagnostics: DiagnosticsLog,
    private val callLogReader: CallLogReader,
) {
    suspend fun reconcileCalls(): Outcome<Int> = composition.reconcileCalls(callLogReader)
}

/**
 * Connects the system-created receivers and the service to the app. Installed once, in
 * `Application.onCreate`, so a receiver that wakes a fresh process always finds its hooks.
 */
object PlatformWiring {

    /** [container] is a provider so that nothing is built until a hook actually fires. */
    fun install(container: () -> AppContainer) {
        PlatformEntryPoints.onSms = { envelope ->
            // A woken process opens local data first, which also re-derives the monitoring state.
            val app = container().also { it.start() }
            val services = app.monitoringServices()
            val state = services?.let { app.monitoringController.observe().first().state }
            if (services == null || (state != MonitoringState.ACTIVE && state != MonitoringState.DEGRADED)) {
                false
            } else {
                services.hub.publish(envelope)
            }
        }
        PlatformEntryPoints.onStopRequested = {
            val app = container().also { it.start() }
            app.monitoringController.stopLocally()
        }
        PlatformEntryPoints.onServiceTimeout = {
            val app = container().also { it.start() }
            app.monitoringServices()?.controller?.onServiceTimeout()
        }
        PlatformEntryPoints.notificationForService = {
            container().notificationController.build(MonitoringStatus(MonitoringState.STARTING, null))
        }
        PlatformEntryPoints.diagnostic = { code ->
            (container().startup.value as? StartupState.Ready)?.repositories?.monitoring?.diagnostics?.record(code)
        }
        PlatformEntryPoints.onBoot = { handleBoot(container().also { it.start() }) }
    }

    private suspend fun handleBoot(container: AppContainer) {
        val services = container.monitoringServices() ?: return
        val settings = container.settingsStore.get()
        val readiness = ReadinessPolicy.evaluateAny(container.readinessInputs().current())
        // Android 15 and later do not let a reboot start a data-sync foreground service.
        val decision = BootPolicy.evaluate(
            settings = settings,
            priorIntent = settings.monitoringIntent,
            readiness = readiness,
            platformAllowsBootStart = Build.VERSION.SDK_INT < BOOT_FGS_RESTRICTED_FROM,
        )
        when (decision) {
            BootDecision.Start -> services.controller.startLocally()
            is BootDecision.StayInactive ->
                services.diagnostics.record("boot.inactive." + decision.reasons.joinToString("-") { it.name })
        }
    }

    private const val BOOT_FGS_RESTRICTED_FROM = 35
}
