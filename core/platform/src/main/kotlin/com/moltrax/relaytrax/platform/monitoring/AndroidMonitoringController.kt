package com.moltrax.relaytrax.platform.monitoring

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.policy.FeatureHealth
import com.moltrax.relaytrax.domain.policy.MonitoringHealth
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.NotificationController
import com.moltrax.relaytrax.domain.ports.PlatformNoticeSource
import com.moltrax.relaytrax.domain.ports.SettingsStore
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The monitoring lifecycle: `INACTIVE`, `STARTING`, `ACTIVE`, `DEGRADED`, `STOPPING`, `BLOCKED`.
 *
 * It reports runtime truth only. Starting needs every readiness gate and shows the indicator
 * before anything else starts; any doubt fails closed. Stop always works, from any state, and
 * announces itself so queued work is cancelled. User intent is saved separately and a restarted
 * process re-derives health from scratch instead of assuming the previous state.
 *
 * Every operation is serialized, so a start and a stop racing each other end in one consistent state.
 */
class AndroidMonitoringController(
    private val settings: SettingsStore,
    private val inputs: MonitoringInputs,
    private val notification: NotificationController,
    private val service: ServiceLauncher,
    private val source: PlatformNoticeSource,
    private val host: SessionHost,
    private val bus: AuthorityChangeBus,
    private val clock: Clock,
    /** When the device last booted. Monitoring that began before it is never resumed implicitly. */
    private val lastBootAt: () -> Instant = { Instant.EPOCH },
) : MonitoringController {

    private val mutex = Mutex()
    private val status = MutableStateFlow(MonitoringStatus(MonitoringState.INACTIVE, null))
    private val sessions = linkedMapOf<Feature, NoticeSession>()
    private var serviceRunning = false

    override fun observe(): Flow<MonitoringStatus> = status.asStateFlow()

    override suspend fun startLocally(): Outcome<MonitoringState> = mutex.withLock {
        val existing = status.value.state
        if (existing == MonitoringState.ACTIVE || existing == MonitoringState.DEGRADED) {
            return@withLock Outcome.Success(existing)
        }
        status.value = MonitoringStatus(MonitoringState.STARTING, null)

        if (inputs.readiness() !is Readiness.Ready) {
            status.value = INACTIVE
            return@withLock refuse(FailureKind.VALIDATION, "Monitoring is not ready to start")
        }

        // The visible indicator comes first: without it nothing may run.
        val startedAt = clock.now()
        if (notification.showActive(MonitoringStatus(MonitoringState.STARTING, startedAt)) is Outcome.Failure) {
            status.value = INACTIVE
            return@withLock refuse(FailureKind.PERMISSION_DENIED, "The monitoring notification could not be shown")
        }
        val launched = service.start()
        if (launched is Outcome.Failure) {
            notification.clear()
            status.value = INACTIVE
            return@withLock launched
        }
        serviceRunning = true
        settings.update { Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.ACTIVE, monitoringStartedAt = startedAt)) }

        val state = settle(startedAt)
        if (state == MonitoringState.BLOCKED) {
            // Nothing healthy to monitor: a start that ends blocked is a refused start, not a running one.
            teardown(emitStopped = false)
            settings.update { Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.INACTIVE, monitoringStartedAt = null)) }
            return@withLock refuse(FailureKind.PERMISSION_DENIED, "No enabled feature could be started")
        }
        Outcome.Success(state)
    }

    override suspend fun stopLocally(): Outcome<Unit> = mutex.withLock {
        status.value = MonitoringStatus(MonitoringState.STOPPING, status.value.startedAt)
        // Intent is cleared even if saving fails: stop must never depend on storage.
        settings.update { Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.INACTIVE, monitoringStartedAt = null)) }
        teardown(emitStopped = true)
        Outcome.Success(Unit)
    }

    /** On resume, service start and permission or approval changes: re-derive health, never assume it. */
    suspend fun reevaluate(): MonitoringState = mutex.withLock {
        val now = status.value
        val startedAt = now.startedAt
        if (now.state == MonitoringState.INACTIVE || now.state == MonitoringState.STOPPING || startedAt == null) {
            return@withLock now.state
        }
        // The app is on screen, so the system allows the service to start again (a restarted process lost it).
        if (!serviceRunning && now.state != MonitoringState.BLOCKED && service.start() is Outcome.Success) {
            serviceRunning = true
        }
        settle(startedAt)
    }

    /**
     * The data-sync allowance ended. The service stops and is not restarted; whatever needs it is
     * delayed, and what a manifest receiver serves (SMS) can stay healthy.
     */
    suspend fun onServiceTimeout(): MonitoringState = mutex.withLock {
        serviceRunning = false
        service.stop()
        val now = status.value
        val startedAt = now.startedAt
        if (startedAt == null || now.state == MonitoringState.INACTIVE) return@withLock now.state
        settle(startedAt)
    }

    /**
     * A restarted process (for example woken by an SMS broadcast) never assumes the old runtime
     * state. If the user's intent is still active it re-derives health without the service, which
     * cannot be started from the background, and reopens only what can work.
     */
    suspend fun reconcileOnProcessStart(): MonitoringState = mutex.withLock {
        if (status.value.state != MonitoringState.INACTIVE) return@withLock status.value.state
        val saved = settings.get()
        val startedAt = saved.monitoringStartedAt
        if (saved.monitoringIntent != MonitoringIntent.ACTIVE || startedAt == null) {
            return@withLock MonitoringState.INACTIVE
        }
        // A reboot ends monitoring. Whether it comes back is the boot policy's decision, not ours.
        if (startedAt.isBefore(lastBootAt())) return@withLock MonitoringState.INACTIVE
        serviceRunning = false
        if (inputs.readiness() !is Readiness.Ready) {
            status.value = MonitoringStatus(MonitoringState.BLOCKED, startedAt)
            notification.showActive(status.value)
            return@withLock MonitoringState.BLOCKED
        }
        settle(startedAt)
    }

    /** Recomputes health, opens or closes sources to match it, and tells the user the truth. */
    private suspend fun settle(startedAt: Instant): MonitoringState {
        val health = inputs.enabledFeatureHealth(serviceRunning).toMutableMap()

        for ((feature, session) in sessions.toMap()) {
            if (health[feature] != FeatureHealth.HEALTHY) {
                session.close()
                sessions.remove(feature)
            }
        }
        for (feature in health.keys.toList()) {
            if (health[feature] != FeatureHealth.HEALTHY || feature in sessions) continue
            val approval = inputs.approval(feature)
            val opened = approval?.let { source.open(it) }
            if (opened is Outcome.Success) {
                sessions[feature] = opened.value
            } else {
                health[feature] = FeatureHealth.BLOCKED
            }
        }
        host.attach(sessions.toMap())

        val state = MonitoringHealth.state(health)
        status.value = MonitoringStatus(state, startedAt)
        if (notification.showActive(status.value) is Outcome.Failure) {
            // The indicator cannot be kept truthful, so nothing may keep running.
            teardown(emitStopped = false)
            status.value = MonitoringStatus(MonitoringState.BLOCKED, startedAt)
            return MonitoringState.BLOCKED
        }
        return state
    }

    private fun teardown(emitStopped: Boolean) {
        sessions.values.forEach(NoticeSession::close)
        sessions.clear()
        host.detach()
        if (emitStopped) bus.emit(AuthorityChange.MonitoringStopped)
        service.stop()
        serviceRunning = false
        notification.clear()
        status.value = INACTIVE
    }

    private fun refuse(kind: FailureKind, message: String): Outcome.Failure =
        Outcome.Failure(Failure(kind, message))

    private companion object {
        val INACTIVE = MonitoringStatus(MonitoringState.INACTIVE, null)
    }
}
