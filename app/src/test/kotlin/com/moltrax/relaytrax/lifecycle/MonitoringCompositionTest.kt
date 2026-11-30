package com.moltrax.relaytrax.lifecycle

import com.moltrax.relaytrax.data.repository.DataStoreCallLogWatermarkStore
import com.moltrax.relaytrax.delivery.DeliveryCoordinator
import com.moltrax.relaytrax.delivery.testing.FakeAuthorityProvider
import com.moltrax.relaytrax.delivery.testing.FakeTokenAuthority
import com.moltrax.relaytrax.delivery.testing.InMemoryDeliveryRepository
import com.moltrax.relaytrax.delivery.testing.InMemoryEventRepository
import com.moltrax.relaytrax.delivery.testing.RecordingAuditLog
import com.moltrax.relaytrax.delivery.testing.RecordingScheduler
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventIdentity
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderRuleDraft
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.ports.DeliveryRepository
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.sms.SenderRuleValidator
import com.moltrax.relaytrax.domain.testing.FakeMonitoringController
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemoryConsentStore
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.domain.testing.InMemorySmsRuleStore
import com.moltrax.relaytrax.domain.testing.RecordingAuthorityChangeBus
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import com.moltrax.relaytrax.domain.testing.TestKeyedHasher
import com.moltrax.relaytrax.platform.source.AndroidPlatformNoticeSource
import com.moltrax.relaytrax.platform.source.CallEventFactory
import com.moltrax.relaytrax.platform.source.CallLogChangeSource
import com.moltrax.relaytrax.platform.source.CallLogReader
import com.moltrax.relaytrax.platform.source.CallLogRow
import com.moltrax.relaytrax.platform.source.DeviceIdentity
import com.moltrax.relaytrax.platform.source.PlatformNoticeHub
import com.moltrax.relaytrax.platform.source.SimInfo
import com.moltrax.relaytrax.platform.source.SmsEnvelope
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeProbe(var ready: Boolean = true) : PermissionProbe {
    override fun snapshot() = CapabilitySnapshot(
        mapOf(
            PermissionKind.RECEIVE_SMS to if (ready) CapabilityStatus.READY else CapabilityStatus.DENIED,
            PermissionKind.READ_CALL_LOG to if (ready) CapabilityStatus.READY else CapabilityStatus.DENIED,
            PermissionKind.READ_PHONE_STATE to if (ready) CapabilityStatus.READY else CapabilityStatus.DENIED,
            PermissionKind.READ_CONTACTS to CapabilityStatus.DENIED,
        ),
        true,
        Instant.EPOCH,
    )
}

private class LogReader : CallLogReader {
    val rows = mutableListOf<CallLogRow>()
    override suspend fun currentMax(): CallLogWatermark =
        rows.maxByOrNull { it.id }?.let { CallLogWatermark(it.id, Instant.ofEpochMilli(it.dateMillis)) }
            ?: CallLogWatermark(0, Instant.EPOCH)
    override suspend fun rowsAfter(afterId: Long, limit: Int) =
        rows.filter { it.id > afterId }.sortedBy { it.id }.take(limit)
}

private class Changes : CallLogChangeSource {
    private var callback: (() -> Unit)? = null
    override fun register(onChange: () -> Unit): AutoCloseable {
        callback = onChange
        return AutoCloseable { callback = null }
    }
    fun fire() { callback?.invoke() }
}

private class RecordingReconciliation : ReconciliationScheduler {
    var schedules = 0
    var cancels = 0
    override fun schedule() { schedules++ }
    override fun cancel() { cancels++ }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MonitoringCompositionTest {

    private val clock = FixedClock(Instant.parse("2026-01-01T01:00:00Z"))
    private val started = Instant.parse("2026-01-01T00:00:00Z")
    private val bus = RecordingAuthorityChangeBus()
    private val settings = InMemorySettingsStore()
    private val consent = InMemoryConsentStore(FixedClock(started), bus)
    private val smsRules = InMemorySmsRuleStore(FixedClock(started))
    private val probe = FakeProbe()
    private val monitoring = FakeMonitoringController()
    private val events = InMemoryEventRepository()
    private val queue = InMemoryDeliveryRepository(events, clock)
    private val authority = FakeAuthorityProvider { clock.now() }.also { it.approve("r1", chat = 100) }
    private val coordinator = DeliveryCoordinator(queue, authority, FakeTokenAuthority(1), RecordingAuditLog(), RecordingScheduler(), clock)
    private val watermarks = DataStoreCallLogWatermarkStore(settings)
    private val diagnostics = DiagnosticsLog(clock)
    private val reconciliation = RecordingReconciliation()
    private val hub = PlatformNoticeHub()
    private val reader = LogReader()
    private val changes = Changes()
    private val identity = EventIdentity(TestKeyedHasher())
    private val device = DeviceIdentity(DeviceId("device"), "Test phone")

    private fun TestScope.composition(sdk: Int = 34, coordinator: DeliveryCoordinator = this@MonitoringCompositionTest.coordinator): MonitoringComposition {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        return MonitoringComposition(
            scope, monitoring, consent, settings, smsRules, probe, watermarks, coordinator,
            CallEventFactory(identity, { device }), clock, diagnostics, reconciliation, sdk,
        )
    }

    private val source = AndroidPlatformNoticeSource(
        hub, identity, { device }, { SimInfo("Carrier", "GB") }, reader, changes, watermarks,
    )

    private fun session(feature: Feature): NoticeSession =
        (source.open(SourceApproval(feature, 1, probe.snapshot())) as Outcome.Success).value

    private suspend fun enableConsent(feature: Feature) {
        val version = if (feature == Feature.SMS_NOTICE) PolicyVersions.SMS_NOTICE else PolicyVersions.CALL_NOTICE
        consent.setLocalConsent(feature, true, version)
        authority.consent = ConsentSnapshot(feature, true, 1, started, version)
    }

    private fun running() = monitoring.emit(MonitoringStatus(MonitoringState.ACTIVE, started))

    private suspend fun addRule(raw: String = "Bank", label: String = "My bank") {
        val draft = SenderRuleDraft(null, SenderInput(raw), label, "*", true)
        val rule = (SenderRuleValidator.validate(draft, emptyList(), "GB", started, SequenceIdFactory("r")) as Outcome.Success).value
        smsRules.save(rule)
    }

    private fun sms(at: Long = 1_767_229_200_000L, sender: String = "Bank", sub: Int? = 1) = SmsEnvelope(sender, at, sub)
    private fun rows() = queue.all

    // SMS path
    @Test
    fun aNewMatchingSmsBecomesOneQueuedMetadataOnlyNotice() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule(); running()
        val composition = composition()
        composition.attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))

        assertTrue(hub.publish(sms()))

        val row = rows().single()
        assertEquals(DeliveryState.PENDING, row.state)
        val notice = (events.get(row.eventId) as Outcome.Success).value
        assertEquals("My bank", (notice.approvedFields as SmsFields).ruleLabel)
        assertEquals("Test phone", notice.deviceLabel)
        assertFalse(notice.toString().contains("Bank\""))
    }

    @Test
    fun repeatedCallbacksAndMultipartPartsQueueExactlyOnce() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule(); running()
        composition().attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))

        repeat(4) { hub.publish(sms()) }
        assertEquals(1, rows().size)

        hub.publish(sms(at = 1_767_229_300_000L))
        assertEquals(2, rows().size)
    }

    @Test
    fun anSmsThatNoRuleMatchesIsDeniedAndLeavesNoQueuedRowOrContent() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule("Bank"); running()
        composition().attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))

        hub.publish(sms(sender = "Stranger"))

        assertTrue(rows().isEmpty())
        assertEquals(listOf("sms.denied.NO_RULE_MATCH"), diagnostics.recent())
    }

    @Test
    fun anSmsOlderThanTheActivationBoundaryIsHistoricalAndNeverQueued() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule(); running()
        composition().attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))

        hub.publish(sms(at = started.toEpochMilli() - 1_000))
        hub.publish(sms(at = started.toEpochMilli()))

        assertTrue(rows().isEmpty())
        assertEquals(listOf("sms.denied.HISTORICAL", "sms.denied.HISTORICAL"), diagnostics.recent())
    }

    @Test
    fun withoutConsentOrWhenMonitoringIsNotRunningNothingIsQueued() = runTest {
        addRule()
        composition().attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))
        monitoring.emit(MonitoringStatus(MonitoringState.ACTIVE, started))
        hub.publish(sms())
        assertEquals(listOf("sms.denied.NO_CONSENT"), diagnostics.recent())

        enableConsent(Feature.SMS_NOTICE)
        monitoring.emit(MonitoringStatus(MonitoringState.INACTIVE, null))
        hub.publish(sms(at = 1_767_229_300_000L))
        assertTrue(rows().isEmpty())
        assertEquals("sms.denied.INACTIVE", diagnostics.recent().last())
    }

    @Test
    fun lostPermissionDeniesAtTheNextEvent() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule(); running()
        composition().attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))
        probe.ready = false
        hub.publish(sms())
        assertTrue(rows().isEmpty())
        assertEquals(listOf("sms.denied.NO_CAPABILITY"), diagnostics.recent())
    }

    @Test
    fun aRejectedFanoutIsRecordedWithItsTypedReasonAndNotRetried() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule(); running()
        authority.approvals.clear()
        composition().attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))

        hub.publish(sms())
        assertEquals(listOf("sms.rejected.NO_RECIPIENT"), diagnostics.recent())
        assertTrue(rows().isEmpty())
    }

    @Test
    fun detachingStopsTheCollectionAndNothingFurtherIsQueued() = runTest {
        enableConsent(Feature.SMS_NOTICE); addRule(); running()
        val composition = composition()
        composition.attach(mapOf(Feature.SMS_NOTICE to session(Feature.SMS_NOTICE)))
        composition.detach()
        assertFalse(hub.publish(sms()))
        assertTrue(rows().isEmpty())
    }

    // Call path
    @Test
    fun openingTheCallSourceSkipsHistoryAndOnlyANewCallIsQueuedWithMinimizedFields() = runTest {
        enableConsent(Feature.CALL_SUMMARY); running()
        settings.update { Outcome.Success(it.copy(callCategories = setOf(CallKind.MISSED))) }
        reader.rows += CallLogRow(1, 3, "+15550001", started.toEpochMilli() - 86_400_000, 0, "Old")
        reader.rows += CallLogRow(2, 3, "+15550002", started.toEpochMilli() - 3_600_000, 0, "Older")
        composition().attach(mapOf(Feature.CALL_SUMMARY to session(Feature.CALL_SUMMARY)))
        assertTrue(rows().isEmpty())

        reader.rows += CallLogRow(3, 3, "+442071838750", started.toEpochMilli() + 600_000, 65, "Ann")
        changes.fire()

        val row = rows().single()
        val notice = (events.get(row.eventId) as Outcome.Success).value
        val fields = notice.approvedFields as CallFields
        assertEquals(CallKind.MISSED, fields.kind)
        assertEquals(65L, fields.durationSeconds)
        assertNull(fields.number)
        assertNull(fields.contactLabel)
        assertEquals(3L, watermarks.read()?.lastId)
    }

    @Test
    fun aCategoryThatIsOffIsDeniedButStillMovesTheWatermarkSoItIsNotReadAgain() = runTest {
        enableConsent(Feature.CALL_SUMMARY); running()
        composition().attach(mapOf(Feature.CALL_SUMMARY to session(Feature.CALL_SUMMARY)))
        reader.rows += CallLogRow(1, 1, "+15550001", started.toEpochMilli() + 600_000, 10, null)
        changes.fire()
        changes.fire()

        assertTrue(rows().isEmpty())
        assertEquals(listOf("call.denied.NO_RULE_MATCH"), diagnostics.recent())
        assertEquals(1L, watermarks.read()?.lastId)
    }

    @Test
    fun anInfrastructureFailureKeepsTheCallEligibleByNotMovingTheWatermark() = runTest {
        enableConsent(Feature.CALL_SUMMARY); running()
        settings.update { Outcome.Success(it.copy(callCategories = setOf(CallKind.MISSED))) }
        val failingQueue = object : DeliveryRepository by queue {
            override suspend fun enqueueAll(
                notice: SafeNotice,
                authorities: List<DeliveryAuthority>,
                now: Instant,
            ): Outcome<FanoutResult> = Outcome.Failure(Failure(FailureKind.STORAGE, "disk"))
        }
        val failing = DeliveryCoordinator(failingQueue, authority, FakeTokenAuthority(1), RecordingAuditLog(), RecordingScheduler(), clock)
        composition(coordinator = failing).attach(mapOf(Feature.CALL_SUMMARY to session(Feature.CALL_SUMMARY)))
        reader.rows += CallLogRow(1, 3, "+15550001", started.toEpochMilli() + 600_000, 5, null)
        changes.fire()

        assertEquals(0L, watermarks.read()?.lastId)
        assertEquals(listOf("call.enqueue.storage"), diagnostics.recent())
    }

    // Degraded API 34+ reconciliation
    @Test
    fun reconciliationReadsOnlyRowsAboveTheWatermarkAndUsesTheSamePath() = runTest {
        enableConsent(Feature.CALL_SUMMARY)
        monitoring.emit(MonitoringStatus(MonitoringState.DEGRADED, started))
        settings.update { Outcome.Success(it.copy(callCategories = setOf(CallKind.MISSED))) }
        watermarks.advance(CallLogWatermark(5, started.plusSeconds(60)))
        reader.rows += CallLogRow(4, 3, "+1", started.toEpochMilli() + 10_000, 1, null)
        reader.rows += CallLogRow(6, 3, "+1", started.toEpochMilli() + 600_000, 2, null)
        reader.rows += CallLogRow(7, 3, "+1", started.toEpochMilli() + 700_000, 3, null)

        val composition = composition()
        assertEquals(2, (composition.reconcileCalls(reader) as Outcome.Success).value)
        assertEquals(2, rows().size)
        assertEquals(7L, watermarks.read()?.lastId)
        assertEquals(0, (composition.reconcileCalls(reader) as Outcome.Success).value)
    }

    @Test
    fun reconciliationDoesNothingWhenStoppedWithoutAWatermarkOrWithTheFeatureOff() = runTest {
        reader.rows += CallLogRow(1, 3, "+1", started.toEpochMilli() + 600_000, 1, null)
        val composition = composition()

        monitoring.emit(MonitoringStatus(MonitoringState.INACTIVE, null))
        enableConsent(Feature.CALL_SUMMARY)
        assertEquals(0, (composition.reconcileCalls(reader) as Outcome.Success).value)

        monitoring.emit(MonitoringStatus(MonitoringState.DEGRADED, started))
        // Never initialized: nothing may be treated as new.
        assertEquals(0, (composition.reconcileCalls(reader) as Outcome.Success).value)

        watermarks.advance(CallLogWatermark(0, Instant.EPOCH))
        consent.setLocalConsent(Feature.CALL_SUMMARY, false, 0)
        assertEquals(0, (composition.reconcileCalls(reader) as Outcome.Success).value)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun reconciliationIsScheduledOnlyWhileDegradedOnAndroid14AndLater() = runTest {
        val composition = composition(sdk = 34)
        composition.start()

        monitoring.emit(MonitoringStatus(MonitoringState.DEGRADED, started))
        assertEquals(1, reconciliation.schedules)

        monitoring.emit(MonitoringStatus(MonitoringState.ACTIVE, started))
        monitoring.emit(MonitoringStatus(MonitoringState.INACTIVE, null))
        assertTrue(reconciliation.cancels >= 1)
        assertEquals(1, reconciliation.schedules)
    }

    @Test
    fun beforeAndroid14TheReconciliationIsNeverScheduled() = runTest {
        composition(sdk = 33).start()
        monitoring.emit(MonitoringStatus(MonitoringState.DEGRADED, started))
        assertEquals(0, reconciliation.schedules)
    }

    @Test
    fun theDiagnosticsLogKeepsOnlySafeCodesAndIsBounded() {
        val log = DiagnosticsLog(clock, capacity = 3)
        log.record("sms.denied.NO_RULE_MATCH")
        log.record("+442071838750 hello")
        log.record("")
        repeat(5) { log.record("code.$it") }
        assertEquals(listOf("code.2", "code.3", "code.4"), log.recent())
        assertTrue(log.recent().all { c -> c.all { it.isLetterOrDigit() || it in "._:-" } })
    }
}
