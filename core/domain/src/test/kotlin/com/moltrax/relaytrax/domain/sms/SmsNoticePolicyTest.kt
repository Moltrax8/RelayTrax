package com.moltrax.relaytrax.domain.sms

import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DenialReason
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.EventIdentity
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.NoticeDecision
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKindHint
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.SenderRuleDraft
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.SmsNoticeContext
import com.moltrax.relaytrax.domain.SmsNoticeInput
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import com.moltrax.relaytrax.domain.testing.TestKeyedHasher
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsNoticePolicyTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val now = t0.plusSeconds(3_600)
    private val received = t0.plusSeconds(600)
    private val ids = SequenceIdFactory("rule")

    private fun capability(sms: CapabilityStatus = CapabilityStatus.READY, notifications: Boolean = true) =
        CapabilitySnapshot(
            permissions = mapOf(PermissionKind.RECEIVE_SMS to sms),
            notificationReady = notifications,
            capturedAt = now,
        )

    private fun context(
        consent: ConsentSnapshot = ConsentSnapshot(Feature.SMS_NOTICE, true, 1, t0, PolicyVersions.SMS_NOTICE),
        capability: CapabilitySnapshot = capability(),
        state: MonitoringState = MonitoringState.ACTIVE,
        startedAt: Instant? = t0,
        boundary: Instant = t0,
        includeSim: Boolean = false,
        region: String? = "GB",
        policyVersion: Int = PolicyVersions.SMS_NOTICE,
        clockNow: Instant = now,
    ) = SmsNoticeContext(consent, capability, state, startedAt, policyVersion, boundary, clockNow, includeSim, region)

    private fun input(
        raw: String = "Bank",
        at: Instant = received,
        sub: Int? = 1,
        simLabel: String? = "SIM 1",
        simRegion: String? = null,
        hint: SenderKindHint = SenderKindHint.AUTO,
        eventId: String = "event-1",
    ) = SmsNoticeInput(EventId(eventId), SenderInput(raw, hint), at, sub, simLabel, simRegion, DeviceId("device"), "Test phone")

    private fun rule(
        raw: String = "Bank",
        hint: SenderKindHint = SenderKindHint.AUTO,
        scope: String = "*",
        enabled: Boolean = true,
        enabledAt: Instant = t0,
        label: String = "My bank",
    ): SenderRule {
        val draft = SenderRuleDraft(null, SenderInput(raw, hint), label, scope, enabled)
        val created = (SenderRuleValidator.validate(draft, emptyList(), "GB", enabledAt, ids) as Outcome.Success).value
        return if (enabled) created else created.copy(enabled = false, enabledAt = null)
    }

    private fun denied(decision: NoticeDecision) = (decision as NoticeDecision.Denied).reason
    private fun allowed(decision: NoticeDecision) = (decision as NoticeDecision.Allowed).notice

    @Test
    fun aMatchingNewMessageIsAllowedAsMetadataOnly() {
        val notice = allowed(SmsNoticePolicy.evaluate(input(), listOf(rule()), context()))
        assertEquals(EventId("event-1"), notice.eventId)
        assertEquals(received, notice.occurredAt)
        assertEquals(Feature.SMS_NOTICE, notice.feature)
        assertEquals("Test phone", notice.deviceLabel)
        val fields = notice.approvedFields as SmsFields
        assertEquals("My bank", fields.ruleLabel)
        assertEquals(PolicyVersions.SMS_NOTICE, notice.policyVersion)
    }

    @Test
    fun theSimIsLeftOutUnlessApproved() {
        val off = allowed(SmsNoticePolicy.evaluate(input(), listOf(rule()), context())).approvedFields as SmsFields
        assertEquals(false, off.simIncluded)
        assertEquals(null, off.simLabel)

        val on = allowed(SmsNoticePolicy.evaluate(input(), listOf(rule()), context(includeSim = true))).approvedFields as SmsFields
        assertEquals(true, on.simIncluded)
        assertEquals("SIM 1", on.simLabel)

        val unknown = allowed(
            SmsNoticePolicy.evaluate(input(simLabel = null), listOf(rule()), context(includeSim = true)),
        ).approvedFields as SmsFields
        assertEquals(true, unknown.simIncluded)
        assertEquals(null, unknown.simLabel)
    }

    @Test
    fun noRulesDisabledAndNonMatchingRulesAreDenied() {
        assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input(), emptyList(), context())))
        assertEquals(DenialReason.RULE_DISABLED, denied(SmsNoticePolicy.evaluate(input(), listOf(rule(enabled = false)), context())))
        assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input("Other"), listOf(rule()), context())))
    }

    @Test
    fun aSpecificSimRuleNeedsTheSameKnownSim() {
        val specific = rule(scope = "2")
        assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input(sub = 1), listOf(specific), context())))
        assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input(sub = null), listOf(specific), context())))
        assertTrue(SmsNoticePolicy.evaluate(input(sub = 2), listOf(specific), context()) is NoticeDecision.Allowed)
    }

    @Test
    fun anEventAtOrBeforeTheActivationBoundaryIsHistorical() {
        val rules = listOf(rule())
        assertEquals(DenialReason.HISTORICAL, denied(SmsNoticePolicy.evaluate(input(at = t0), rules, context())))
        assertEquals(DenialReason.HISTORICAL, denied(SmsNoticePolicy.evaluate(input(at = t0.minusSeconds(1)), rules, context())))
        assertTrue(SmsNoticePolicy.evaluate(input(at = t0.plusMillis(1)), rules, context()) is NoticeDecision.Allowed)
    }

    @Test
    fun theEffectiveBoundaryIsTheLatestOfConsentMonitoringAndRuleEnable() {
        val laterRule = rule(enabledAt = t0.plusSeconds(1_000))
        assertEquals(DenialReason.HISTORICAL, denied(SmsNoticePolicy.evaluate(input(at = t0.plusSeconds(1_000)), listOf(laterRule), context())))
        assertTrue(SmsNoticePolicy.evaluate(input(at = t0.plusSeconds(1_001)), listOf(laterRule), context()) is NoticeDecision.Allowed)

        val lateMonitoring = context(startedAt = t0.plusSeconds(2_000), clockNow = t0.plusSeconds(9_000))
        assertEquals(DenialReason.HISTORICAL, denied(SmsNoticePolicy.evaluate(input(at = t0.plusSeconds(2_000)), listOf(rule()), lateMonitoring)))

        val lateConsent = context(
            consent = ConsentSnapshot(Feature.SMS_NOTICE, true, 2, t0.plusSeconds(3_000), PolicyVersions.SMS_NOTICE),
            clockNow = t0.plusSeconds(9_000),
        )
        assertEquals(DenialReason.HISTORICAL, denied(SmsNoticePolicy.evaluate(input(at = t0.plusSeconds(3_000)), listOf(rule()), lateConsent)))
    }

    @Test
    fun futureEventsBeyondFiveMinutesOfSkewAreDenied() {
        val boundary = now.plusSeconds(300)
        assertTrue(SmsNoticePolicy.evaluate(input(at = boundary), listOf(rule()), context()) is NoticeDecision.Allowed)
        assertEquals(
            DenialReason.FUTURE_EVENT,
            denied(SmsNoticePolicy.evaluate(input(at = boundary.plusMillis(1)), listOf(rule()), context())),
        )
    }

    @Test
    fun consentPolicyVersionCapabilityAndMonitoringGateEverything() {
        val rules = listOf(rule())
        assertEquals(
            DenialReason.NO_CONSENT,
            denied(SmsNoticePolicy.evaluate(input(), rules, context(consent = ConsentSnapshot(Feature.SMS_NOTICE, false, 0, null, 0)))),
        )
        assertEquals(
            DenialReason.POLICY_OUTDATED,
            denied(SmsNoticePolicy.evaluate(input(), rules, context(consent = ConsentSnapshot(Feature.SMS_NOTICE, true, 1, t0, PolicyVersions.SMS_NOTICE + 1)))),
        )
        assertEquals(
            DenialReason.NO_CAPABILITY,
            denied(SmsNoticePolicy.evaluate(input(), rules, context(capability = capability(sms = CapabilityStatus.DENIED)))),
        )
        assertEquals(
            DenialReason.NO_CAPABILITY,
            denied(SmsNoticePolicy.evaluate(input(), rules, context(capability = CapabilitySnapshot(emptyMap(), true, now)))),
        )
        assertEquals(
            DenialReason.NOTIFICATION_UNAVAILABLE,
            denied(SmsNoticePolicy.evaluate(input(), rules, context(capability = capability(notifications = false)))),
        )
        assertEquals(DenialReason.INACTIVE, denied(SmsNoticePolicy.evaluate(input(), rules, context(state = MonitoringState.INACTIVE))))
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, denied(SmsNoticePolicy.evaluate(input(), rules, context(state = MonitoringState.BLOCKED))))
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, denied(SmsNoticePolicy.evaluate(input(), rules, context(startedAt = null))))
    }

    @Test
    fun aDegradedMonitorStillDeliversSms() {
        assertTrue(SmsNoticePolicy.evaluate(input(), listOf(rule()), context(state = MonitoringState.DEGRADED)) is NoticeDecision.Allowed)
    }

    @Test
    fun localNumbersUseThePhoneRegionThenTheSimRegionAndOtherwiseAreAmbiguous() {
        val numberRule = rule("+442071838750")
        val local = "020 7183 8750"
        assertTrue(SmsNoticePolicy.evaluate(input(local), listOf(numberRule), context(region = "GB")) is NoticeDecision.Allowed)
        assertTrue(SmsNoticePolicy.evaluate(input(local, simRegion = "GB"), listOf(numberRule), context(region = null)) is NoticeDecision.Allowed)
        assertEquals(
            DenialReason.AMBIGUOUS_SENDER,
            denied(SmsNoticePolicy.evaluate(input(local), listOf(numberRule), context(region = null))),
        )
        assertEquals(
            DenialReason.NO_RULE_MATCH,
            denied(SmsNoticePolicy.evaluate(input(local), listOf(numberRule), context(region = "US"))),
        )
        assertTrue(SmsNoticePolicy.evaluate(input("+44 20 7183 8750"), listOf(numberRule), context(region = null)) is NoticeDecision.Allowed)
    }

    @Test
    fun shortCodesAndPhoneNumbersAreNeverConfusedAndThereIsNoSuffixMatch() {
        val shortRule = rule("12345", SenderKindHint.SHORT_CODE)
        assertTrue(SmsNoticePolicy.evaluate(input("12345"), listOf(shortRule), context()) is NoticeDecision.Allowed)
        for (other in listOf("412345", "1234", "012345", "+12345")) {
            val decision = SmsNoticePolicy.evaluate(input(other), listOf(shortRule), context())
            assertEquals(DenialReason.NO_RULE_MATCH, denied(decision))
        }

        val numberRule = rule("+442071838750")
        for (suffix in listOf("1838750", "071838750", "+2071838750", "7183 8750")) {
            assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input(suffix), listOf(numberRule), context())))
        }
    }

    @Test
    fun alphanumericMatchingIsExactAfterNormalization() {
        val alnum = rule("Bank")
        assertTrue(SmsNoticePolicy.evaluate(input("  BANK "), listOf(alnum), context()) is NoticeDecision.Allowed)
        assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input("BANKS"), listOf(alnum), context())))
        assertEquals(DenialReason.NO_RULE_MATCH, denied(SmsNoticePolicy.evaluate(input("MYBANK"), listOf(alnum), context())))
    }

    @Test
    fun multipartPartsShareOneEventIdentityAndTheNoticeKeepsIt() {
        val identity = EventIdentity(TestKeyedHasher())
        val partOne = identity.sms("Bank", received, 1)
        val partTwo = identity.sms("Bank", received, 1)
        assertEquals(partOne, partTwo)
        assertNotEquals(partOne, identity.sms("Bank", received, 2))
        assertNotEquals(partOne, identity.sms("Bank", received.plusMillis(1), 1))

        val first = allowed(SmsNoticePolicy.evaluate(input(eventId = partOne.value), listOf(rule()), context()))
        val second = allowed(SmsNoticePolicy.evaluate(input(eventId = partTwo.value), listOf(rule()), context()))
        assertEquals(first.eventId, second.eventId)
    }

    @Test
    fun theDataPathHasNoSlotForMessageContent() {
        val forbidden = listOf("body", "text", "message", "otp", "content", "code", "raw")
        val classes = listOf(SmsNoticeInput::class.java, SmsFields::class.java, SafeNotice::class.java, SmsNoticeContext::class.java)
        for (type in classes) {
            for (field in type.declaredFields.map { it.name.lowercase() }) {
                for (word in forbidden) {
                    assertTrue("${type.simpleName}.$field", !field.contains(word))
                }
            }
        }
    }

    @Test
    fun anEnabledRuleStillAllowsWhenADisabledRuleForTheSameSenderExists() {
        val off = rule(enabled = false, label = "Old rule")
        val on = rule(label = "Active")
        val notice = allowed(SmsNoticePolicy.evaluate(input(), listOf(off, on), context()))
        assertEquals("Active", (notice.approvedFields as SmsFields).ruleLabel)
    }
}
