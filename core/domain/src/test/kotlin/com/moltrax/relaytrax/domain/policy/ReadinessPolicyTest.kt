package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PolicyVersions
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadinessPolicyTest {

    private val granted = Instant.parse("2026-01-01T00:00:00Z")

    private fun consent(
        feature: Feature,
        enabled: Boolean = true,
        policyVersion: Int = ReadinessPolicy.currentPolicyVersion(feature),
    ) = ConsentSnapshot(
        feature = feature,
        enabled = enabled,
        generation = if (enabled) 1 else 0,
        grantedAt = if (enabled) granted else null,
        policyVersion = if (enabled) policyVersion else 0,
    )

    private fun readyInput() = ReadinessInput(
        onboardingComplete = true,
        consents = Feature.entries.associateWith { consent(it) },
        capabilities = Feature.entries.associateWith { CapabilityResult.Ready },
        notificationReady = true,
        hasApprovedRecipient = true,
        hasToken = true,
        monitoringAvailable = true,
    )

    private fun blocked(input: ReadinessInput, feature: Feature = Feature.SMS_NOTICE) =
        (ReadinessPolicy.evaluate(input, feature) as Readiness.Blocked).reasons

    @Test
    fun everyPrerequisiteMetIsReady() {
        assertEquals(Readiness.Ready, ReadinessPolicy.evaluate(readyInput(), Feature.SMS_NOTICE))
        assertEquals(Readiness.Ready, ReadinessPolicy.evaluate(readyInput(), Feature.CALL_SUMMARY))
    }

    @Test
    fun emptyInputIsBlockedWithEveryReason() {
        val empty = ReadinessInput(
            onboardingComplete = false,
            consents = emptyMap(),
            capabilities = emptyMap(),
            notificationReady = false,
            hasApprovedRecipient = false,
            hasToken = false,
            monitoringAvailable = false,
        )
        assertEquals(
            setOf(
                ReadinessReason.ONBOARDING_INCOMPLETE,
                ReadinessReason.CONSENT_MISSING,
                ReadinessReason.PERMISSION_MISSING,
                ReadinessReason.TOKEN_MISSING,
                ReadinessReason.RECIPIENT_MISSING,
                ReadinessReason.NOTIFICATIONS_BLOCKED,
                ReadinessReason.MONITORING_UNAVAILABLE,
            ),
            blocked(empty),
        )
    }

    @Test
    fun eachMissingPrerequisiteBlocksOnItsOwn() {
        val base = readyInput()
        assertEquals(setOf(ReadinessReason.ONBOARDING_INCOMPLETE), blocked(base.copy(onboardingComplete = false)))
        assertEquals(setOf(ReadinessReason.TOKEN_MISSING), blocked(base.copy(hasToken = false)))
        assertEquals(setOf(ReadinessReason.RECIPIENT_MISSING), blocked(base.copy(hasApprovedRecipient = false)))
        assertEquals(setOf(ReadinessReason.NOTIFICATIONS_BLOCKED), blocked(base.copy(notificationReady = false)))
        assertEquals(setOf(ReadinessReason.MONITORING_UNAVAILABLE), blocked(base.copy(monitoringAvailable = false)))
    }

    @Test
    fun disabledConsentBlocksAndGrantingPermissionIsNotConsent() {
        val input = readyInput().copy(
            consents = mapOf(Feature.SMS_NOTICE to consent(Feature.SMS_NOTICE, enabled = false)),
        )
        assertEquals(setOf(ReadinessReason.CONSENT_MISSING), blocked(input))
    }

    @Test
    fun outdatedPolicyVersionIsOnlyPolicyOutdated() {
        val stale = consent(Feature.SMS_NOTICE, policyVersion = PolicyVersions.SMS_NOTICE + 1)
        val input = readyInput().copy(
            consents = readyInput().consents + (Feature.SMS_NOTICE to stale),
            hasToken = false,
        )
        assertEquals(setOf(ReadinessReason.POLICY_OUTDATED), blocked(input))
    }

    @Test
    fun outdatedPolicyVersionAppliesToTheCallFeatureToo() {
        val feature = Feature.CALL_SUMMARY
        val stale = consent(feature, policyVersion = ReadinessPolicy.currentPolicyVersion(feature) + 1)
        val input = readyInput().copy(consents = mapOf(feature to stale))
        assertEquals(setOf(ReadinessReason.POLICY_OUTDATED), blocked(input, feature))
    }

    @Test
    fun deniedUnknownAndAbsentCapabilitiesAreBlockedUnsupportedIsDistinct() {
        val base = readyInput()
        for (result in listOf(CapabilityResult.Denied, CapabilityResult.Unknown)) {
            val input = base.copy(capabilities = mapOf(Feature.SMS_NOTICE to result))
            assertEquals(setOf(ReadinessReason.PERMISSION_MISSING), blocked(input))
        }
        assertEquals(
            setOf(ReadinessReason.PERMISSION_MISSING),
            blocked(base.copy(capabilities = emptyMap())),
        )
        assertEquals(
            setOf(ReadinessReason.PERMISSION_UNSUPPORTED),
            blocked(base.copy(capabilities = mapOf(Feature.SMS_NOTICE to CapabilityResult.Unsupported))),
        )
    }

    @Test
    fun featuresAreEvaluatedIndependently() {
        val input = readyInput().copy(
            capabilities = mapOf(
                Feature.SMS_NOTICE to CapabilityResult.Ready,
                Feature.CALL_SUMMARY to CapabilityResult.Denied,
            ),
        )
        assertEquals(Readiness.Ready, ReadinessPolicy.evaluate(input, Feature.SMS_NOTICE))
        assertTrue(ReadinessPolicy.evaluate(input, Feature.CALL_SUMMARY) is Readiness.Blocked)
        assertEquals(Readiness.Ready, ReadinessPolicy.evaluateAny(input))
    }

    @Test
    fun evaluateAnyIsBlockedWhenNoFeatureIsReady() {
        val result = ReadinessPolicy.evaluateAny(readyInput().copy(hasToken = false))
        assertEquals(Readiness.Blocked(setOf(ReadinessReason.TOKEN_MISSING)), result)
    }
}
