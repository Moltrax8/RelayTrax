package com.moltrax.relaytrax.feature

import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.policy.ReadinessInput
import com.moltrax.relaytrax.domain.policy.ReadinessPolicy
import com.moltrax.relaytrax.domain.testing.FakeLockCredentialVerifier
import com.moltrax.relaytrax.domain.testing.FakeMonitoringController
import com.moltrax.relaytrax.domain.testing.FakeMonotonicClock
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.TestAuthorityChangeBus
import com.moltrax.relaytrax.feature.dashboard.DashboardMessage
import com.moltrax.relaytrax.feature.dashboard.DashboardViewModel
import com.moltrax.relaytrax.monitoring.UnavailableMonitoringController
import com.moltrax.relaytrax.security.AndroidAppLockController
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = FixedClock()
    private val verifier = FakeLockCredentialVerifier()
    private val controller = FakeMonitoringController()

    private fun readyInput() = ReadinessInput(
        onboardingComplete = true,
        consents = Feature.entries.associateWith {
            ConsentSnapshot(it, true, 1, Instant.parse("2026-01-01T00:00:00Z"), ReadinessPolicy.currentPolicyVersion(it))
        },
        capabilities = Feature.entries.associateWith { CapabilityResult.Ready },
        notificationReady = true,
        hasApprovedRecipient = true,
        hasToken = true,
        monitoringAvailable = true,
    )

    private var input = readyInput()

    private fun TestScope.lockFor(settings: Settings) = AndroidAppLockController(
        InMemorySettingsStore(settings),
        verifier,
        clock,
        FakeMonotonicClock(),
        CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
    )

    private fun TestScope.viewModel(
        settings: Settings = Settings.default(DeviceId("d")),
        monitoring: com.moltrax.relaytrax.domain.ports.MonitoringController = controller,
    ) = DashboardViewModel(
        settings = InMemorySettingsStore(settings),
        readinessInputs = { input },
        monitoring = monitoring,
        lock = lockFor(settings),
    )

    @Test
    fun blockedReadinessNeverCallsTheController() = runTest {
        input = input.copy(hasToken = false)
        val vm = viewModel()

        assertTrue(vm.requestStart() is Outcome.Failure)
        assertEquals(0, controller.startCalls)
        assertEquals(DashboardMessage.NOT_READY, vm.state.value.message)
        assertTrue(vm.state.value.readiness is Readiness.Blocked)
    }

    @Test
    fun readyStartGoesThroughTheControllerOnly() = runTest {
        val vm = viewModel()
        assertTrue(vm.requestStart() is Outcome.Success)
        assertEquals(1, controller.startCalls)
        assertEquals(DashboardMessage.STARTED, vm.state.value.message)
    }

    @Test
    fun anUnsupportedControllerIsReportedAsUnavailable() = runTest {
        val vm = viewModel(monitoring = UnavailableMonitoringController(TestAuthorityChangeBus()))
        val result = vm.requestStart()
        assertEquals(FailureKind.UNSUPPORTED, (result as Outcome.Failure).failure.kind)
        assertEquals(DashboardMessage.UNAVAILABLE, vm.state.value.message)
    }

    @Test
    fun otherControllerFailuresAreAGenericStartFailure() = runTest {
        controller.startResult = Outcome.Failure(Failure(FailureKind.STORAGE, "x"))
        val vm = viewModel()
        vm.requestStart()
        assertEquals(DashboardMessage.START_FAILED, vm.state.value.message)
    }

    @Test
    fun aLockedAppMustAuthenticateBeforeStartAndCancellationLeavesItStopped() = runTest {
        val locked = Settings.default(DeviceId("d")).copy(
            appLockEnabled = true,
            appLockMethod = LockMethod.DEVICE_CREDENTIAL,
        )
        val vm = viewModel(locked)

        verifier.result = Outcome.Failure(Failure(FailureKind.USER_CANCELLED, "cancelled"))
        assertTrue(vm.requestStart() is Outcome.Failure)
        assertEquals(0, controller.startCalls)
        assertEquals(DashboardMessage.LOCKED, vm.state.value.message)

        verifier.result = Outcome.Success(Unit)
        assertTrue(vm.requestStart() is Outcome.Success)
        assertEquals(1, controller.startCalls)
    }

    @Test
    fun stopIsAlwaysReachableEvenWhenLockedBlockedAndNotOnboarded() = runTest {
        input = input.copy(onboardingComplete = false, hasToken = false)
        val locked = Settings.default(DeviceId("d")).copy(
            appLockEnabled = true,
            appLockMethod = LockMethod.BIOMETRIC,
        )
        val vm = viewModel(locked)

        assertTrue(vm.stop() is Outcome.Success)
        assertEquals(1, controller.stopCalls)
        assertEquals(DashboardMessage.STOPPED, vm.state.value.message)
        assertEquals(0, verifier.requestedMethods.size)
    }

    @Test
    fun statusFollowsTheControllerAndNeverAStoredIntention() = runTest {
        val vm = viewModel()
        assertEquals(MonitoringState.INACTIVE, vm.state.value.status.state)
        controller.emit(MonitoringStatus(MonitoringState.ACTIVE, Instant.parse("2026-01-01T00:00:00Z")))
        assertEquals(MonitoringState.ACTIVE, vm.state.value.status.state)
    }

    @Test
    fun theProductionControllerIsHonestlyUnavailableAndStopEmitsTheChange() = runTest {
        val bus = TestAuthorityChangeBus()
        val unavailable = UnavailableMonitoringController(bus)

        assertEquals(
            MonitoringStatus(MonitoringState.BLOCKED, null),
            unavailable.observe().first(),
        )
        assertEquals(
            FailureKind.UNSUPPORTED,
            (unavailable.startLocally() as Outcome.Failure).failure.kind,
        )

        val seen = mutableListOf<AuthorityChange>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            bus.observe().collect { seen += it }
        }
        assertTrue(unavailable.stopLocally() is Outcome.Success)
        assertEquals(listOf<AuthorityChange>(AuthorityChange.MonitoringStopped), seen)
    }
}
