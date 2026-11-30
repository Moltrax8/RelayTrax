package com.moltrax.relaytrax.platform.monitoring

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PlatformNoticeEvent
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.policy.FeatureHealth
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.policy.ReadinessReason
import com.moltrax.relaytrax.domain.ports.NotificationController
import com.moltrax.relaytrax.domain.ports.PlatformNoticeSource
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class TrackedSession(val feature: Feature) : NoticeSession {
    var closed = false
    override val events: Flow<PlatformNoticeEvent> = emptyFlow()
    override fun close() { closed = true }
}

private class ScriptedSource : PlatformNoticeSource {
    val opened = mutableListOf<TrackedSession>()
    val failFor = mutableSetOf<Feature>()

    override fun open(approval: SourceApproval): Outcome<NoticeSession> {
        if (approval.feature in failFor) {
            return Outcome.Failure(Failure(FailureKind.PERMISSION_DENIED, "no"))
        }
        return Outcome.Success(TrackedSession(approval.feature).also { opened += it })
    }

    fun open(feature: Feature) = opened.filter { it.feature == feature && !it.closed }
}

private class FakeInputs : MonitoringInputs {
    var readiness: Readiness = Readiness.Ready
    var health = mutableMapOf(Feature.SMS_NOTICE to FeatureHealth.HEALTHY, Feature.CALL_SUMMARY to FeatureHealth.HEALTHY)
    val noApproval = mutableSetOf<Feature>()
    var lastServiceRunning: Boolean? = null

    override suspend fun readiness() = readiness

    /** Calls need the service, so they are delayed whenever it is not running. */
    override suspend fun enabledFeatureHealth(serviceRunning: Boolean): Map<Feature, FeatureHealth> {
        lastServiceRunning = serviceRunning
        return health.mapValues { (feature, value) ->
            if (feature == Feature.CALL_SUMMARY && !serviceRunning) FeatureHealth.BLOCKED else value
        }
    }

    override suspend fun approval(feature: Feature): SourceApproval? =
        if (feature in noApproval) null else SourceApproval(feature, 1, CapabilitySnapshot(emptyMap(), true, Instant.EPOCH))
}

class AndroidMonitoringControllerTest {

    private val clock = FixedClock(Instant.parse("2026-01-01T00:00:00Z"))
    private val settings = InMemorySettingsStore()
    private val inputs = FakeInputs()
    private val source = ScriptedSource()
    private val bus = RecordingAuthorityChangeBus()
    private val events = mutableListOf<String>()
    private var indicatorFails = false
    private var serviceFails = false

    private val notification = object : NotificationController {
        val shown = mutableListOf<MonitoringState>()
        override fun showActive(status: MonitoringStatus): Outcome<Unit> {
            events += "indicator:${status.state}"
            if (indicatorFails) return Outcome.Failure(Failure(FailureKind.PERMISSION_DENIED, "blocked"))
            shown += status.state
            return Outcome.Success(Unit)
        }
        override fun clear(): Outcome<Unit> { events += "indicator:cleared"; return Outcome.Success(Unit) }
    }

    private val service = object : ServiceLauncher {
        var starts = 0
        var stops = 0
        override fun start(): Outcome<Unit> {
            events += "service:start"
            if (serviceFails) return Outcome.Failure(Failure(FailureKind.UNSUPPORTED, "no"))
            starts++
            return Outcome.Success(Unit)
        }
        override fun stop() { events += "service:stop"; stops++ }
    }

    private val host = object : SessionHost {
        var attached: Set<Feature> = emptySet()
        var detaches = 0
        override fun attach(sessions: Map<Feature, NoticeSession>) { attached = sessions.keys.toSet() }
        override fun detach() { attached = emptySet(); detaches++ }
    }

    private val controller = AndroidMonitoringController(settings, inputs, notification, service, source, host, bus, clock)

    private suspend fun start() = controller.startLocally()
    private fun state() = (controller.observe() as kotlinx.coroutines.flow.StateFlow<MonitoringStatus>).value

    // P08-01
    @Test
    fun aHealthyStartIsActiveShowsTheIndicatorBeforeStartingAnythingAndPersistsIntent() = runTest {
        val result = start()
        assertEquals(MonitoringState.ACTIVE, (result as Outcome.Success).value)
        assertEquals(MonitoringState.ACTIVE, state().state)
        assertEquals(clock.now(), state().startedAt)

        assertTrue(events.indexOf("indicator:STARTING") < events.indexOf("service:start"))
        assertEquals(setOf(Feature.SMS_NOTICE, Feature.CALL_SUMMARY), host.attached)
        assertEquals(MonitoringIntent.ACTIVE, settings.get().monitoringIntent)
        assertEquals(clock.now(), settings.get().monitoringStartedAt)
    }

    @Test
    fun oneBlockedFeatureMakesItDegradedAndNoHealthyFeatureRefusesTheStart() = runTest {
        inputs.health[Feature.CALL_SUMMARY] = FeatureHealth.BLOCKED
        assertEquals(MonitoringState.DEGRADED, (start() as Outcome.Success).value)
        assertEquals(setOf(Feature.SMS_NOTICE), host.attached)
        controller.stopLocally()

        inputs.health[Feature.SMS_NOTICE] = FeatureHealth.BLOCKED
        val refused = start()
        assertTrue(refused is Outcome.Failure)
        assertEquals(MonitoringState.INACTIVE, state().state)
        assertEquals(MonitoringIntent.INACTIVE, settings.get().monitoringIntent)
        assertTrue(host.attached.isEmpty())
    }

    @Test
    fun anEnabledFeatureWithoutAnApprovalOrASourceIsBlockedNotAssumedHealthy() = runTest {
        inputs.noApproval += Feature.CALL_SUMMARY
        assertEquals(MonitoringState.DEGRADED, (start() as Outcome.Success).value)
        controller.stopLocally()

        source.failFor += Feature.SMS_NOTICE
        inputs.noApproval.clear()
        assertEquals(MonitoringState.DEGRADED, (start() as Outcome.Success).value)
        assertEquals(setOf(Feature.CALL_SUMMARY), host.attached)
    }

    @Test
    fun noEnabledFeatureIsBlockedAndNeverLabelledActive() = runTest {
        inputs.health.clear()
        val refused = start()
        assertTrue(refused is Outcome.Failure)
        assertEquals(MonitoringState.INACTIVE, state().state)
    }

    @Test
    fun notReadyStartsNothingAndShowsNothing() = runTest {
        inputs.readiness = Readiness.Blocked(setOf(ReadinessReason.TOKEN_MISSING))
        val result = start()
        assertEquals(FailureKind.VALIDATION, (result as Outcome.Failure).failure.kind)
        assertTrue(events.isEmpty())
        assertEquals(MonitoringState.INACTIVE, state().state)
        assertTrue(source.opened.isEmpty())
    }

    @Test
    fun aMissingIndicatorMeansNothingStarts() = runTest {
        indicatorFails = true
        val result = start()
        assertEquals(FailureKind.PERMISSION_DENIED, (result as Outcome.Failure).failure.kind)
        assertEquals(0, service.starts)
        assertTrue(source.opened.isEmpty())
        assertEquals(MonitoringIntent.INACTIVE, settings.get().monitoringIntent)
    }

    @Test
    fun aServiceThatCannotStartLeavesNoIndicatorBehind() = runTest {
        serviceFails = true
        assertTrue(start() is Outcome.Failure)
        assertEquals("indicator:cleared", events.last())
        assertEquals(MonitoringState.INACTIVE, state().state)
        assertTrue(source.opened.isEmpty())
    }

    @Test
    fun startingTwiceDoesNotOpenSourcesTwice() = runTest {
        start()
        val first = source.opened.size
        assertEquals(MonitoringState.ACTIVE, (start() as Outcome.Success).value)
        assertEquals(first, source.opened.size)
        assertEquals(1, service.starts)
    }

    @Test
    fun permissionLossDegradesAndRegainRestoresWithoutRestartingTheService() = runTest {
        start()
        inputs.health[Feature.CALL_SUMMARY] = FeatureHealth.BLOCKED
        assertEquals(MonitoringState.DEGRADED, controller.reevaluate())
        assertTrue(source.open(Feature.CALL_SUMMARY).isEmpty())
        assertEquals(setOf(Feature.SMS_NOTICE), host.attached)

        inputs.health[Feature.CALL_SUMMARY] = FeatureHealth.HEALTHY
        assertEquals(MonitoringState.ACTIVE, controller.reevaluate())
        assertEquals(1, source.open(Feature.CALL_SUMMARY).size)
        assertEquals(1, service.starts)

        inputs.health[Feature.SMS_NOTICE] = FeatureHealth.BLOCKED
        inputs.health[Feature.CALL_SUMMARY] = FeatureHealth.BLOCKED
        assertEquals(MonitoringState.BLOCKED, controller.reevaluate())
        assertTrue(host.attached.isEmpty())
        assertEquals(MonitoringState.BLOCKED, notification.shown.last())
    }

    @Test
    fun theDataSyncTimeoutStopsTheServiceOnceNeverRestartsItAndKeepsSmsServed() = runTest {
        start()
        val stopsBefore = service.stops
        assertEquals(MonitoringState.DEGRADED, controller.onServiceTimeout())
        assertEquals(stopsBefore + 1, service.stops)
        assertEquals(false, inputs.lastServiceRunning)
        assertEquals(setOf(Feature.SMS_NOTICE), host.attached)
        assertEquals(1, service.starts)
        assertEquals(MonitoringState.DEGRADED, notification.shown.last())
    }

    @Test
    fun aTimeoutWithOnlyServiceDependentFeaturesIsBlocked() = runTest {
        inputs.health.remove(Feature.SMS_NOTICE)
        start()
        assertEquals(MonitoringState.BLOCKED, controller.onServiceTimeout())
        assertEquals(1, service.starts)
    }

    @Test
    fun anIndicatorThatCannotBeKeptTruthfulStopsEverything() = runTest {
        start()
        indicatorFails = true
        assertEquals(MonitoringState.BLOCKED, controller.reevaluate())
        assertTrue(host.attached.isEmpty())
        assertTrue(source.opened.all { it.closed })
    }

    // P08-02
    @Test
    fun stopClosesEverythingEmitsTheStopAndClearsTheIndicator() = runTest {
        start()
        val result = controller.stopLocally()
        assertTrue(result is Outcome.Success)
        assertEquals(MonitoringState.INACTIVE, state().state)
        assertNull(state().startedAt)
        assertTrue(source.opened.all { it.closed })
        assertEquals(listOf<AuthorityChange>(AuthorityChange.MonitoringStopped), bus.changes)
        assertEquals("indicator:cleared", events.last())
        assertEquals(MonitoringIntent.INACTIVE, settings.get().monitoringIntent)
        assertNull(settings.get().monitoringStartedAt)
    }

    @Test
    fun stopWorksFromBlockedAndWhenAlreadyInactive() = runTest {
        start()
        inputs.health.keys.forEach { inputs.health[it] = FeatureHealth.BLOCKED }
        controller.reevaluate()
        assertEquals(MonitoringState.BLOCKED, state().state)
        assertTrue(controller.stopLocally() is Outcome.Success)

        assertTrue(controller.stopLocally() is Outcome.Success)
        assertEquals(2, bus.changes.size)
        assertEquals(MonitoringState.INACTIVE, state().state)
    }

    @Test
    fun aRacingStartAndStopAlwaysEndConsistent() = runBlocking {
        repeat(25) {
            val local = AndroidMonitoringController(
                settings, inputs, notification, service, ScriptedSource(), host, bus, clock,
            )
            val results = listOf(
                async(Dispatchers.Default) { local.startLocally() },
                async(Dispatchers.Default) { local.stopLocally() },
                async(Dispatchers.Default) { local.startLocally() },
                async(Dispatchers.Default) { local.stopLocally() },
            ).awaitAll()
            assertTrue(results.all { it is Outcome.Success || it is Outcome.Failure })

            val finalState = (local.observe() as kotlinx.coroutines.flow.StateFlow<MonitoringStatus>).value.state
            assertTrue(finalState == MonitoringState.INACTIVE || finalState == MonitoringState.ACTIVE)
            if (finalState == MonitoringState.INACTIVE) assertTrue(host.attached.isEmpty())
            local.stopLocally()
        }
    }

    @Test
    fun revokingAnApprovalOnTheNextCheckBlocksThatFeature() = runTest {
        start()
        inputs.noApproval += Feature.SMS_NOTICE
        inputs.health[Feature.SMS_NOTICE] = FeatureHealth.BLOCKED
        assertEquals(MonitoringState.DEGRADED, controller.reevaluate())
        assertFalse(Feature.SMS_NOTICE in host.attached)
    }

    // Process restart
    @Test
    fun aRestartedProcessWithActiveIntentReopensOnlyWhatCanWorkWithoutTheService() = runTest {
        val started = clock.now().minusSeconds(3_600)
        settings.update { Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.ACTIVE, monitoringStartedAt = started)) }

        assertEquals(MonitoringState.DEGRADED, controller.reconcileOnProcessStart())
        assertEquals(started, state().startedAt)
        assertEquals(setOf(Feature.SMS_NOTICE), host.attached)
        assertEquals(0, service.starts)
        assertEquals(false, inputs.lastServiceRunning)
    }

    @Test
    fun monitoringThatBeganBeforeTheLastRebootIsNeverResumedImplicitly() = runTest {
        val started = clock.now().minusSeconds(3_600)
        settings.update { Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.ACTIVE, monitoringStartedAt = started)) }
        val afterReboot = AndroidMonitoringController(
            settings, inputs, notification, service, source, host, bus, clock,
            lastBootAt = { clock.now().minusSeconds(60) },
        )
        assertEquals(MonitoringState.INACTIVE, afterReboot.reconcileOnProcessStart())
        assertTrue(source.opened.isEmpty())
        assertEquals(0, service.starts)

        val sameBoot = AndroidMonitoringController(
            settings, inputs, notification, service, source, host, bus, clock,
            lastBootAt = { started.minusSeconds(60) },
        )
        assertEquals(MonitoringState.DEGRADED, sameBoot.reconcileOnProcessStart())
    }

    @Test
    fun aRestartedProcessWithoutIntentOrWithoutAStartTimeStaysInactive() = runTest {
        assertEquals(MonitoringState.INACTIVE, controller.reconcileOnProcessStart())
        settings.update { Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.ACTIVE)) }
        assertEquals(MonitoringState.INACTIVE, controller.reconcileOnProcessStart())
        assertTrue(source.opened.isEmpty())
    }

    @Test
    fun aRestartedProcessThatIsNoLongerReadyIsBlockedAndOpensNothing() = runTest {
        settings.update {
            Outcome.Success(it.copy(monitoringIntent = MonitoringIntent.ACTIVE, monitoringStartedAt = clock.now().minusSeconds(60)))
        }
        inputs.readiness = Readiness.Blocked(setOf(ReadinessReason.PERMISSION_MISSING))
        assertEquals(MonitoringState.BLOCKED, controller.reconcileOnProcessStart())
        assertTrue(source.opened.isEmpty())
        assertEquals(MonitoringState.BLOCKED, notification.shown.last())
        assertEquals(MonitoringIntent.ACTIVE, settings.get().monitoringIntent)
    }

    @Test
    fun reconcilingAnAlreadyRunningControllerChangesNothing() = runTest {
        start()
        val opened = source.opened.size
        assertEquals(MonitoringState.ACTIVE, controller.reconcileOnProcessStart())
        assertEquals(opened, source.opened.size)
    }
}
