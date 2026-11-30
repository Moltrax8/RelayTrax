package com.moltrax.relaytrax.domain.calls

import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.CallNoticeContext
import com.moltrax.relaytrax.domain.CallSummaryInput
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
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.format.NoticeFormatter
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.testing.TestKeyedHasher
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPolicyTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val now = t0.plusSeconds(3_600)
    private val started = t0.plusSeconds(600)

    private fun capability(
        log: CapabilityStatus = CapabilityStatus.READY,
        phone: CapabilityStatus = CapabilityStatus.READY,
        contacts: CapabilityStatus = CapabilityStatus.READY,
        notifications: Boolean = true,
    ) = CapabilitySnapshot(
        mapOf(
            PermissionKind.READ_CALL_LOG to log,
            PermissionKind.READ_PHONE_STATE to phone,
            PermissionKind.READ_CONTACTS to contacts,
        ),
        notifications,
        now,
    )

    private val consent = ConsentSnapshot(Feature.CALL_SUMMARY, true, 1, t0, PolicyVersions.CALL_NOTICE)

    private fun context(
        consent: ConsentSnapshot = this.consent,
        capability: CapabilitySnapshot = capability(),
        state: MonitoringState = MonitoringState.ACTIVE,
        startedAt: Instant? = t0,
        watermark: CallLogWatermark? = CallLogWatermark(0, Instant.EPOCH),
        allowed: Set<CallField> = setOf(CallField.CATEGORY, CallField.DURATION),
        categories: Set<CallKind> = setOf(CallKind.MISSED, CallKind.INCOMING),
        clockNow: Instant = now,
        policyVersion: Int = PolicyVersions.CALL_NOTICE,
    ) = CallNoticeContext(consent, capability, state, startedAt, policyVersion, t0, watermark, clockNow, allowed, categories)

    private fun input(
        id: Long = 10,
        category: Int = 3,
        at: Instant = started,
        duration: Long? = 65,
        number: String? = "+442071838750",
        contact: String? = "Ann",
        sim: String? = "SIM 1",
    ) = CallSummaryInput(EventId("c$id"), id, category, number, contact, at, duration, 1, sim, DeviceId("d"), "Test phone")

    private fun denied(decision: NoticeDecision) = (decision as NoticeDecision.Denied).reason
    private fun allowed(decision: NoticeDecision) = (decision as NoticeDecision.Allowed).notice
    private fun fields(decision: NoticeDecision) = allowed(decision).approvedFields as CallFields

    // P05-01
    @Test
    fun everyDocumentedCategoryMapsAndEverythingElseIsExplicitlyUnsupported() {
        val supported = mapOf(
            1 to CallKind.INCOMING, 2 to CallKind.OUTGOING, 3 to CallKind.MISSED,
            5 to CallKind.REJECTED, 6 to CallKind.BLOCKED,
        )
        for ((value, kind) in supported) {
            assertEquals(CategoryResult.Supported(kind), CallCategoryMapper.map(value))
        }
        assertEquals(CategoryResult.Unsupported(UnsupportedCallCategory.VOICEMAIL), CallCategoryMapper.map(4))
        assertEquals(CategoryResult.Unsupported(UnsupportedCallCategory.ANSWERED_EXTERNALLY), CallCategoryMapper.map(7))
        assertEquals(CategoryResult.Unsupported(UnsupportedCallCategory.UNKNOWN_PLATFORM_VALUE), CallCategoryMapper.map(8))
        assertEquals(CategoryResult.Unsupported(UnsupportedCallCategory.UNKNOWN_PLATFORM_VALUE), CallCategoryMapper.map(1_000))
        assertEquals(CategoryResult.Unsupported(UnsupportedCallCategory.INVALID), CallCategoryMapper.map(0))
        assertEquals(CategoryResult.Unsupported(UnsupportedCallCategory.INVALID), CallCategoryMapper.map(-1))
    }

    @Test
    fun unsupportedCategoriesNeverBecomeANotice() {
        for (platform in listOf(4, 7, 8, 0, -3)) {
            assertEquals(DenialReason.UNSUPPORTED_CATEGORY, denied(CallNoticePolicy.evaluate(input(category = platform), context())))
        }
    }

    @Test
    fun aCategoryTheUserDidNotOptIntoIsDeniedAndTheDefaultIsEmpty() {
        assertEquals(DenialReason.NO_RULE_MATCH, denied(CallNoticePolicy.evaluate(input(category = 2), context())))
        assertEquals(DenialReason.NO_RULE_MATCH, denied(CallNoticePolicy.evaluate(input(), context(categories = emptySet()))))
        assertEquals(CallKind.MISSED, fields(CallNoticePolicy.evaluate(input(), context())).kind)
    }

    // P05-02
    @Test
    fun missingValuesStayDistinctFromZeroAndAreShownAsUnknownOnlyWhenApproved() {
        val all = setOf(CallField.CATEGORY, CallField.DURATION, CallField.CONTACT, CallField.NUMBER, CallField.SIM)
        val zero = fields(CallNoticePolicy.evaluate(input(duration = 0), context(allowed = all)))
        val unknown = fields(CallNoticePolicy.evaluate(input(duration = null, contact = null, sim = null, number = null), context(allowed = all)))
        assertEquals(0L, zero.durationSeconds)
        assertNull(unknown.durationSeconds)

        val zeroText = text(CallNoticePolicy.evaluate(input(duration = 0), context(allowed = all)))
        val unknownText = text(CallNoticePolicy.evaluate(input(duration = null, contact = null, sim = null, number = null), context(allowed = all)))
        assertTrue(zeroText.contains("Duration: 0s"))
        for (line in listOf("Duration: unknown", "Contact: unknown", "Number: unknown", "SIM: unknown")) {
            assertTrue(unknownText.contains(line))
        }

        val minimal = text(CallNoticePolicy.evaluate(input(duration = null), context()))
        assertTrue(minimal.contains("Duration: unknown"))
        assertFalse(minimal.contains("Contact"))
        assertFalse(minimal.contains("Number"))
    }

    // P05-03
    @Test
    fun permissionLossAndMissingOptionalContactsAreHandled() {
        assertEquals(DenialReason.NO_CAPABILITY, denied(CallNoticePolicy.evaluate(input(), context(capability = capability(log = CapabilityStatus.DENIED)))))
        assertEquals(DenialReason.NO_CAPABILITY, denied(CallNoticePolicy.evaluate(input(), context(capability = capability(phone = CapabilityStatus.DENIED)))))
        assertEquals(DenialReason.NO_CAPABILITY, denied(CallNoticePolicy.evaluate(input(), context(capability = CapabilitySnapshot(emptyMap(), true, now)))))
        assertEquals(DenialReason.NOTIFICATION_UNAVAILABLE, denied(CallNoticePolicy.evaluate(input(), context(capability = capability(notifications = false)))))

        val noContacts = capability(contacts = CapabilityStatus.DENIED)
        val allowed = CallFieldPolicy.allowedFields(
            consent, noContacts, setOf(CallField.CATEGORY, CallField.CONTACT, CallField.DURATION), CallFieldPolicy.availableFor(noContacts),
        )
        assertEquals(setOf(CallField.CATEGORY, CallField.DURATION), allowed)
        assertTrue(CallNoticePolicy.evaluate(input(), context(capability = noContacts)) is NoticeDecision.Allowed)
    }

    // P05-04
    @Test
    fun theActivationBoundaryIsStrictAndTakesTheLatestOfConsentAndMonitoring() {
        assertEquals(DenialReason.HISTORICAL, denied(CallNoticePolicy.evaluate(input(at = t0), context())))
        assertTrue(CallNoticePolicy.evaluate(input(at = t0.plusMillis(1)), context()) is NoticeDecision.Allowed)

        val lateMonitoring = context(startedAt = t0.plusSeconds(2_000), clockNow = t0.plusSeconds(9_000))
        assertEquals(DenialReason.HISTORICAL, denied(CallNoticePolicy.evaluate(input(at = t0.plusSeconds(2_000)), lateMonitoring)))
        assertTrue(CallNoticePolicy.evaluate(input(at = t0.plusSeconds(2_001)), lateMonitoring) is NoticeDecision.Allowed)

        val lateConsent = context(
            consent = ConsentSnapshot(Feature.CALL_SUMMARY, true, 2, t0.plusSeconds(3_000), PolicyVersions.CALL_NOTICE),
            clockNow = t0.plusSeconds(9_000),
        )
        assertEquals(DenialReason.HISTORICAL, denied(CallNoticePolicy.evaluate(input(at = t0.plusSeconds(3_000)), lateConsent)))
    }

    @Test
    fun theWatermarkMustExistAndBothTheIdAndTheDateMustBeNewer() {
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, denied(CallNoticePolicy.evaluate(input(), context(watermark = null))))

        val seen = CallLogWatermark(10, started.minusSeconds(60))
        assertEquals(DenialReason.HISTORICAL, denied(CallNoticePolicy.evaluate(input(id = 10), context(watermark = seen))))
        assertEquals(DenialReason.HISTORICAL, denied(CallNoticePolicy.evaluate(input(id = 9), context(watermark = seen))))
        assertTrue(CallNoticePolicy.evaluate(input(id = 11), context(watermark = seen)) is NoticeDecision.Allowed)

        val sameDate = CallLogWatermark(5, started)
        assertEquals(DenialReason.HISTORICAL, denied(CallNoticePolicy.evaluate(input(id = 11), context(watermark = sameDate))))
    }

    @Test
    fun anEmptyLogWatermarkAcceptsTheFirstNewCall() {
        val empty = CallLogWatermark(0, Instant.EPOCH)
        assertTrue(CallNoticePolicy.evaluate(input(id = 1), context(watermark = empty)) is NoticeDecision.Allowed)
    }

    @Test
    fun eventsMoreThanFiveMinutesAheadAreDenied() {
        val edge = now.plusSeconds(300)
        assertTrue(CallNoticePolicy.evaluate(input(at = edge), context()) is NoticeDecision.Allowed)
        assertEquals(DenialReason.FUTURE_EVENT, denied(CallNoticePolicy.evaluate(input(at = edge.plusMillis(1)), context())))
    }

    @Test
    fun staleVersionRevokedConsentAndInactiveMonitoringDeny() {
        val stale = ConsentSnapshot(Feature.CALL_SUMMARY, true, 1, t0, PolicyVersions.CALL_NOTICE + 1)
        assertEquals(DenialReason.POLICY_OUTDATED, denied(CallNoticePolicy.evaluate(input(), context(consent = stale))))
        val revoked = ConsentSnapshot(Feature.CALL_SUMMARY, false, 2, null, 0)
        assertEquals(DenialReason.NO_CONSENT, denied(CallNoticePolicy.evaluate(input(), context(consent = revoked))))
        assertEquals(DenialReason.INACTIVE, denied(CallNoticePolicy.evaluate(input(), context(state = MonitoringState.INACTIVE))))
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, denied(CallNoticePolicy.evaluate(input(), context(state = MonitoringState.BLOCKED))))
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, denied(CallNoticePolicy.evaluate(input(), context(startedAt = null))))
    }

    @Test
    fun repeatedCallbacksShareOneEventIdentity() {
        val identity = EventIdentity(TestKeyedHasher())
        val device = DeviceId("d")
        assertEquals(identity.call(device, 10), identity.call(device, 10))
        assertNotEquals(identity.call(device, 10), identity.call(device, 11))
        assertNotEquals(identity.call(device, 10), identity.call(DeviceId("e"), 10))
    }

    // P05-05
    @Test
    fun onlyApprovedFieldsLeavethePolicyAndCategoryCannotBeRemoved() {
        val minimal = fields(CallNoticePolicy.evaluate(input(), context(allowed = emptySet())))
        assertEquals(setOf(CallField.CATEGORY), minimal.includedFields)
        assertNull(minimal.durationSeconds)
        assertNull(minimal.contactLabel)
        assertNull(minimal.number)
        assertNull(minimal.simLabel)

        val withNumber = fields(CallNoticePolicy.evaluate(input(), context(allowed = setOf(CallField.CATEGORY, CallField.NUMBER))))
        assertEquals("+442071838750", withNumber.number)
        assertNull(withNumber.contactLabel)
    }

    @Test
    fun optionalFieldsNeedSelectionPermissionAndAvailabilityAndConsentOffMeansCategoryOnly() {
        val capability = capability()
        val every = CallField.entries.toSet()
        val available = CallFieldPolicy.availableFor(capability)
        assertEquals(every, CallFieldPolicy.allowedFields(consent, capability, every, available))
        assertEquals(setOf(CallField.CATEGORY), CallFieldPolicy.allowedFields(consent, capability, emptySet(), available))
        assertEquals(
            setOf(CallField.CATEGORY, CallField.SIM),
            CallFieldPolicy.allowedFields(consent, capability, setOf(CallField.SIM), available),
        )
        assertEquals(
            setOf(CallField.CATEGORY),
            CallFieldPolicy.allowedFields(consent, capability, every, emptySet()),
        )
        val off = ConsentSnapshot(Feature.CALL_SUMMARY, false, 0, null, 0)
        assertEquals(setOf(CallField.CATEGORY), CallFieldPolicy.allowedFields(off, capability, every, available))
    }

    @Test
    fun controlCharactersAndOverlongValuesAreCleanedBeforeTheyReachTheNotice() {
        val all = setOf(CallField.CATEGORY, CallField.CONTACT, CallField.NUMBER)
        val noisy = input(contact = "A\u0007nn", number = "+44 20 \n7183 8750")
        val result = fields(CallNoticePolicy.evaluate(noisy, context(allowed = all)))
        assertEquals("Ann", result.contactLabel)
        assertEquals("+44 20 7183 8750", result.number)

        val blank = fields(CallNoticePolicy.evaluate(input(contact = "   ", number = "\u0007"), context(allowed = all)))
        assertNull(blank.contactLabel)
        assertNull(blank.number)

        val long = fields(CallNoticePolicy.evaluate(input(contact = "x".repeat(500)), context(allowed = all)))
        assertEquals(128, long.contactLabel!!.length)
    }

    // P05-06 / P05-07
    @Test
    fun theCallPathHasNoRecordingAudioOrHistoryImportSurface() {
        val names = listOf(CallSummaryInput::class.java, CallNoticeContext::class.java, CallFields::class.java)
            .flatMap { type -> type.declaredFields.map { it.name.lowercase() } }
        for (forbidden in listOf("audio", "record", "recording", "transcript", "history", "import", "body")) {
            assertTrue(forbidden, names.none { it.contains(forbidden) })
        }
    }

    private fun text(decision: NoticeDecision): String =
        (NoticeFormatter.format(allowed(decision), ZoneOffset.UTC) as Outcome.Success).value
}
