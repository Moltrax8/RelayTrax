package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringIntent
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.Settings
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class MonitoringHealthTest {

    private val healthy = FeatureHealth.HEALTHY
    private val blocked = FeatureHealth.BLOCKED

    @Test
    fun everyEnabledFeatureHealthyIsActive() {
        assertEquals(MonitoringState.ACTIVE, MonitoringHealth.state(mapOf(Feature.SMS_NOTICE to healthy)))
        assertEquals(
            MonitoringState.ACTIVE,
            MonitoringHealth.state(mapOf(Feature.SMS_NOTICE to healthy, Feature.CALL_SUMMARY to healthy)),
        )
    }

    @Test
    fun someHealthyAndSomeNotIsDegradedInEitherOrder() {
        assertEquals(
            MonitoringState.DEGRADED,
            MonitoringHealth.state(mapOf(Feature.SMS_NOTICE to healthy, Feature.CALL_SUMMARY to blocked)),
        )
        assertEquals(
            MonitoringState.DEGRADED,
            MonitoringHealth.state(mapOf(Feature.SMS_NOTICE to blocked, Feature.CALL_SUMMARY to healthy)),
        )
    }

    @Test
    fun noHealthyFeatureIsBlockedAndSoIsHavingNothingEnabled() {
        assertEquals(MonitoringState.BLOCKED, MonitoringHealth.state(mapOf(Feature.SMS_NOTICE to blocked)))
        assertEquals(
            MonitoringState.BLOCKED,
            MonitoringHealth.state(mapOf(Feature.SMS_NOTICE to blocked, Feature.CALL_SUMMARY to blocked)),
        )
        assertEquals(MonitoringState.BLOCKED, MonitoringHealth.state(emptyMap()))
    }
}

class BootPolicyTest {

    private val base = Settings.default(DeviceId("d")).copy(
        autostart = true,
        onboardingCompletedAt = Instant.parse("2026-01-01T00:00:00Z"),
    )

    private fun reasons(decision: BootDecision) = (decision as BootDecision.StayInactive).reasons

    @Test
    fun everythingInPlaceStarts() {
        assertEquals(BootDecision.Start, BootPolicy.evaluate(base, MonitoringIntent.ACTIVE, Readiness.Ready))
    }

    @Test
    fun theDefaultSettingsNeverStartAfterABoot() {
        val decision = BootPolicy.evaluate(
            Settings.default(DeviceId("d")), MonitoringIntent.ACTIVE, Readiness.Ready,
        )
        assertEquals(
            setOf(BootBlockReason.PREFERENCE_OFF, BootBlockReason.ONBOARDING_INCOMPLETE),
            reasons(decision),
        )
    }

    @Test
    fun noPriorActiveIntentStaysInactive() {
        assertEquals(
            setOf(BootBlockReason.NO_PRIOR_INTENT),
            reasons(BootPolicy.evaluate(base, MonitoringIntent.INACTIVE, Readiness.Ready)),
        )
    }

    @Test
    fun aReadinessFailureIsATypedReasonAndNeverAnApprovalBypass() {
        val blocked = Readiness.Blocked(setOf(ReadinessReason.PERMISSION_MISSING, ReadinessReason.TOKEN_MISSING))
        assertEquals(
            setOf(BootBlockReason.NOT_READY),
            reasons(BootPolicy.evaluate(base, MonitoringIntent.ACTIVE, blocked)),
        )
    }

    @Test
    fun aPlatformThatForbidsBootStartIsRespectedAndReasonsAccumulate() {
        assertEquals(
            setOf(BootBlockReason.PLATFORM_RESTRICTED),
            reasons(BootPolicy.evaluate(base, MonitoringIntent.ACTIVE, Readiness.Ready, platformAllowsBootStart = false)),
        )
        assertEquals(
            setOf(BootBlockReason.PREFERENCE_OFF, BootBlockReason.NO_PRIOR_INTENT, BootBlockReason.PLATFORM_RESTRICTED),
            reasons(
                BootPolicy.evaluate(
                    base.copy(autostart = false), MonitoringIntent.INACTIVE, Readiness.Ready, platformAllowsBootStart = false,
                ),
            ),
        )
    }
}
