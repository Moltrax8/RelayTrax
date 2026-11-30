package com.moltrax.relaytrax.delivery.scenario

import com.moltrax.relaytrax.domain.Feature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticEndToEndTest {

    private fun run(scenario: String) = SyntheticScenarioHarness().run(SyntheticCase(scenario, Feature.SMS_NOTICE, scenario))

    // P10-02
    @Test
    fun anAllowedNoticeSurvivesBeingOfflineAndIsAcknowledgedOnce() {
        val result = run("offline-queue-then-acknowledged-send")
        assertTrue(result.safeDetail, result.passed)
    }

    @Test
    fun anUnknownSenderAndWithdrawnConsentSendNothing() {
        for (scenario in listOf("unknown-sender-is-denied", "withdrawn-consent-is-denied")) {
            val result = run(scenario)
            assertTrue("$scenario: ${result.safeDetail}", result.passed)
        }
    }

    @Test
    fun revokingARecipientOrStoppingMonitoringStopsDeliveryAtOnce() {
        for (scenario in listOf("revoked-recipient-is-never-sent-to", "stopping-cancels-everything-queued")) {
            val result = run(scenario)
            assertTrue("$scenario: ${result.safeDetail}", result.passed)
        }
    }

    @Test
    fun aBrokenScenarioIsReportedAsFailedRatherThanPassing() {
        val unknown = run("no-such-scenario")
        assertFalse(unknown.passed)
        assertEquals("Unknown scenario", unknown.safeDetail)
    }

    @Test
    fun theCaseAndResultTypesRefuseOutOfRangeValues() {
        assertTrue(runCatching { SyntheticCase("", Feature.SMS_NOTICE, "x") }.isFailure)
        assertTrue(runCatching { SyntheticCase("x", Feature.SMS_NOTICE, "y".repeat(129)) }.isFailure)
        assertTrue(runCatching { ScenarioResult("x", true, "") }.isFailure)
        assertTrue(runCatching { ScenarioResult("x", true, "z".repeat(257)) }.isFailure)
    }
}
