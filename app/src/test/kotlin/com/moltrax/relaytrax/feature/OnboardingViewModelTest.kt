package com.moltrax.relaytrax.feature

import com.moltrax.relaytrax.MainDispatcherRule
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemoryConsentStore
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.TestAuthorityChangeBus
import com.moltrax.relaytrax.feature.onboarding.OnboardingMessage
import com.moltrax.relaytrax.feature.onboarding.OnboardingViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val clock = FixedClock()
    private val settings = InMemorySettingsStore()
    private val consent = InMemoryConsentStore(clock, TestAuthorityChangeBus())

    private fun viewModel() = OnboardingViewModel(settings, consent, clock)

    @Test
    fun freshInstallIsDisabledAndIncomplete() = runTest {
        val vm = viewModel()
        val state = vm.state.value
        assertFalse(state.disclosureAccepted)
        assertFalse(state.canComplete)
        assertFalse(state.completed)
        assertTrue(state.consents.values.none { it })
        assertEquals(MonitoringIntent.INACTIVE, settings.get().monitoringIntent)
    }

    @Test
    fun completionNeedsTheRecordedDisclosure() = runTest {
        val vm = viewModel()
        assertTrue(vm.completeOnboarding() is Outcome.Failure)
        assertEquals(OnboardingMessage.DISCLOSURE_REQUIRED, vm.state.value.message)
        assertNull(settings.get().onboardingCompletedAt)
    }

    @Test
    fun staleAndFutureDisclosureVersionsAreRejected() = runTest {
        val vm = viewModel()
        assertTrue(vm.acceptDisclosure(PolicyVersions.DISCLOSURE - 1) is Outcome.Failure)
        assertTrue(vm.acceptDisclosure(PolicyVersions.DISCLOSURE + 1) is Outcome.Failure)
        assertEquals(0, settings.get().disclosureVersion)
        assertTrue(vm.acceptDisclosure(PolicyVersions.DISCLOSURE) is Outcome.Success)
        assertEquals(PolicyVersions.DISCLOSURE, settings.get().disclosureVersion)
        assertTrue(vm.state.value.disclosureAccepted)
    }

    @Test
    fun completionNeedsNoConsentPermissionsTokenOrRecipientAndNeverStartsMonitoring() = runTest {
        val vm = viewModel()
        vm.acceptDisclosure(PolicyVersions.DISCLOSURE)
        assertTrue(vm.state.value.canComplete)

        assertTrue(vm.completeOnboarding() is Outcome.Success)
        assertEquals(clock.now(), settings.get().onboardingCompletedAt)
        assertEquals(MonitoringIntent.INACTIVE, settings.get().monitoringIntent)
        Feature.entries.forEach { assertFalse(consent.get(it).enabled) }
    }

    @Test
    fun completingTwiceKeepsTheFirstCompletionTime() = runTest {
        val vm = viewModel()
        vm.acceptDisclosure(PolicyVersions.DISCLOSURE)
        vm.completeOnboarding()
        val first = settings.get().onboardingCompletedAt
        clock.instant = clock.instant.plusSeconds(3600)
        vm.completeOnboarding()
        assertEquals(first, settings.get().onboardingCompletedAt)
    }

    @Test
    fun deviceLabelIsNormalizedAndBounded() = runTest {
        val vm = viewModel()
        assertTrue(vm.setDeviceLabel("  My   phone \n ") is Outcome.Success)
        assertEquals("My phone", settings.get().deviceLabel)

        assertTrue(vm.setDeviceLabel("a".repeat(64)) is Outcome.Success)
        assertEquals(64, settings.get().deviceLabel.length)

        for (bad in listOf("", "   ", "a".repeat(65), "bad\u0007label")) {
            assertTrue("rejects <$bad>", vm.setDeviceLabel(bad) is Outcome.Failure)
            assertEquals(OnboardingMessage.INVALID_LABEL, vm.state.value.message)
            assertEquals(64, settings.get().deviceLabel.length)
        }
    }

    @Test
    fun phoneRegionMustBeIsoAlpha2() = runTest {
        val vm = viewModel()
        assertTrue(vm.setPhoneRegion(" us ") is Outcome.Success)
        assertEquals("US", settings.get().phoneRegion)
        for (bad in listOf("", "U", "USA", "1A", "U-")) {
            assertTrue("rejects <$bad>", vm.setPhoneRegion(bad) is Outcome.Failure)
            assertEquals(OnboardingMessage.INVALID_REGION, vm.state.value.message)
        }
        assertEquals("US", settings.get().phoneRegion)
    }

    @Test
    fun consentIsAnExplicitDecisionThatNeedsTheDisclosureFirst() = runTest {
        val vm = viewModel()
        assertTrue(vm.setFeatureConsent(Feature.SMS_NOTICE, true) is Outcome.Failure)
        assertFalse(consent.get(Feature.SMS_NOTICE).enabled)

        vm.acceptDisclosure(PolicyVersions.DISCLOSURE)
        assertTrue(vm.setFeatureConsent(Feature.SMS_NOTICE, true) is Outcome.Success)

        val snapshot = consent.get(Feature.SMS_NOTICE)
        assertTrue(snapshot.enabled)
        assertEquals(1L, snapshot.generation)
        assertEquals(PolicyVersions.SMS_NOTICE, snapshot.policyVersion)
        assertNotNull(snapshot.grantedAt)
        assertEquals(true, vm.state.value.consents[Feature.SMS_NOTICE])
        assertEquals(false, vm.state.value.consents[Feature.CALL_SUMMARY])
        assertFalse("consent does not complete onboarding", vm.state.value.completed)
    }

    @Test
    fun consentCanBeRevokedAndEveryChangeEmitsAnAuthorityChange() = runTest {
        val bus = TestAuthorityChangeBus()
        val changes = mutableListOf<AuthorityChange>()
        val local = InMemoryConsentStore(clock, bus)
        val vm = OnboardingViewModel(settings, local, clock)
        vm.acceptDisclosure(PolicyVersions.DISCLOSURE)

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            bus.observe().collect { changes += it }
        }
        vm.setFeatureConsent(Feature.CALL_SUMMARY, true)
        vm.setFeatureConsent(Feature.CALL_SUMMARY, false)

        val snapshot = local.get(Feature.CALL_SUMMARY)
        assertFalse(snapshot.enabled)
        assertEquals(2L, snapshot.generation)
        assertNull(snapshot.grantedAt)
        assertEquals(2, changes.size)
    }
}
