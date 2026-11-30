package com.moltrax.relaytrax.platform.source

import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventIdentity
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PlatformNoticeEvent
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.ports.CallLogWatermarkStore
import com.moltrax.relaytrax.domain.testing.TestKeyedHasher
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeWatermarkStore(private val log: MutableList<String>) : CallLogWatermarkStore {
    var value: CallLogWatermark? = null
    override suspend fun read(): CallLogWatermark? = value
    override suspend fun advance(next: CallLogWatermark): Outcome<CallLogWatermark> {
        val current = value
        value = if (current == null) next else CallLogWatermark(maxOf(current.lastId, next.lastId), maxOf(current.lastDate, next.lastDate))
        log += "advance:${value!!.lastId}"
        return Outcome.Success(value!!)
    }
}

private class FakeCallLog : CallLogReader {
    val rows = mutableListOf<CallLogRow>()
    override suspend fun currentMax(): CallLogWatermark =
        rows.maxByOrNull { it.id }?.let { CallLogWatermark(it.id, Instant.ofEpochMilli(it.dateMillis)) }
            ?: CallLogWatermark(0, Instant.EPOCH)

    override suspend fun rowsAfter(afterId: Long, limit: Int): List<CallLogRow> =
        rows.filter { it.id > afterId }.sortedBy { it.id }.take(limit)
}

private class FakeChanges(private val log: MutableList<String>) : CallLogChangeSource {
    private var callback: (() -> Unit)? = null
    var registrations = 0
    var closed = 0
    override fun register(onChange: () -> Unit): AutoCloseable {
        log += "register"
        registrations++
        callback = onChange
        return AutoCloseable { closed++ }
    }
    fun fire() { callback?.invoke() }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SourceTest {

    private val order = mutableListOf<String>()
    private val hub = PlatformNoticeHub()
    private val callLog = FakeCallLog()
    private val changes = FakeChanges(order)
    private val watermarks = FakeWatermarkStore(order)
    private val device = DeviceIdentity(DeviceId("device"), "Test phone")
    private val source = AndroidPlatformNoticeSource(
        hub = hub,
        identity = EventIdentity(TestKeyedHasher()),
        device = { device },
        sims = object : SimInfoProvider {
            override fun info(subscriptionId: Int?) =
                if (subscriptionId == 1) SimInfo("Carrier A", "GB") else SimInfo(null, null)
        },
        callLog = callLog,
        callChanges = changes,
        watermarks = watermarks,
    )

    private fun approval(feature: Feature) = SourceApproval(feature, 1, CapabilitySnapshot(emptyMap(), true, Instant.EPOCH))
    private fun open(feature: Feature): NoticeSession = (source.open(approval(feature)) as Outcome.Success).value

    private fun kotlinx.coroutines.test.TestScope.collect(session: NoticeSession, into: MutableList<PlatformNoticeEvent>): Job =
        launch(UnconfinedTestDispatcher(testScheduler)) { session.events.collect { into += it } }

    private fun row(id: Long, type: Int = 3, at: Long = 1_700_000_000_000L + id * 1_000) =
        CallLogRow(id, type, "+442071838750", at, 0, null)

    // SMS
    @Test
    fun aReceivedSmsBecomesOneEventWithMetadataOnly() = runTest {
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.SMS_NOTICE), events)

        assertTrue(hub.publish(SmsEnvelope("Bank", 1_700_000_000_000L, 1)))

        val input = (events.single() as PlatformNoticeEvent.Sms).input
        assertEquals("Bank", input.sender.raw)
        assertEquals(Instant.ofEpochMilli(1_700_000_000_000L), input.receivedAt)
        assertEquals(1, input.subscriptionId)
        assertEquals("Carrier A", input.simLabel)
        assertEquals("GB", input.simRegion)
        assertEquals("Test phone", input.deviceLabel)
        job.cancel()
    }

    @Test
    fun repeatedCallbacksAndMultipartPartsAreOneEventAndADifferentTimeIsAnother() = runTest {
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.SMS_NOTICE), events)

        val part = SmsEnvelope("Bank", 1_700_000_000_000L, 1)
        hub.publish(part)
        hub.publish(part)
        hub.publish(part.copy())
        assertEquals(1, events.size)

        hub.publish(part.copy(receivedAtMillis = 1_700_000_005_000L))
        hub.publish(part.copy(subscriptionId = 2))
        assertEquals(3, events.size)
        assertEquals(3, events.map { (it as PlatformNoticeEvent.Sms).input.eventId }.toSet().size)
        job.cancel()
    }

    @Test
    fun withNoListenerAnSmsIsDroppedAndAClosedSessionStopsEmitting() = runTest {
        assertFalse(hub.publish(SmsEnvelope("Bank", 1L, null)))

        val events = mutableListOf<PlatformNoticeEvent>()
        val session = open(Feature.SMS_NOTICE)
        val job = collect(session, events)
        hub.publish(SmsEnvelope("Bank", 2L, null))
        assertEquals(1, events.size)

        session.close()
        session.close()
        hub.publish(SmsEnvelope("Bank", 3L, null))
        assertEquals(1, events.size)
        job.cancel()
    }

    @Test
    fun anUnreadableSenderBecomesAnExplicitUnknownNotACrash() = runTest {
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.SMS_NOTICE), events)
        hub.publish(SmsEnvelope("\u0007\u0008", 1L, null))
        assertEquals("unknown", (events.single() as PlatformNoticeEvent.Sms).input.sender.raw)
        job.cancel()
    }

    // Calls
    @Test
    fun openingACallSessionSkipsHistoryAndEmitsOnlyNewRows() = runTest {
        callLog.rows += listOf(row(1), row(2), row(3))
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.CALL_SUMMARY), events)

        assertTrue(events.isEmpty())
        assertEquals(CallLogWatermark(3, Instant.ofEpochMilli(row(3).dateMillis)), watermarks.value)
        assertTrue(order.indexOf("advance:3") < order.indexOf("register"))

        callLog.rows += row(4, type = 1)
        changes.fire()
        val call = (events.single() as PlatformNoticeEvent.Call).input
        assertEquals(4L, call.callLogId)
        assertEquals(1, call.platformCategory)
        job.cancel()
    }

    @Test
    fun anEmptyLogIsRecordedAsZeroAndTheFirstCallIsNew() = runTest {
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.CALL_SUMMARY), events)
        assertEquals(CallLogWatermark(0, Instant.EPOCH), watermarks.value)

        callLog.rows += row(1)
        changes.fire()
        assertEquals(1, events.size)
        job.cancel()
    }

    @Test
    fun repeatedChangeSignalsNeverReEmitARowEvenBeforeTheWatermarkAdvances() = runTest {
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.CALL_SUMMARY), events)

        callLog.rows += row(1)
        changes.fire()
        changes.fire()
        changes.fire()
        assertEquals(1, events.size)

        callLog.rows += row(2)
        changes.fire()
        assertEquals(listOf(1L, 2L), events.map { (it as PlatformNoticeEvent.Call).input.callLogId })
        job.cancel()
    }

    @Test
    fun aReopenedSessionAfterAPermissionGapSkipsTheCallsInTheGap() = runTest {
        val first = mutableListOf<PlatformNoticeEvent>()
        val firstSession = open(Feature.CALL_SUMMARY)
        val firstJob = collect(firstSession, first)
        callLog.rows += row(1)
        changes.fire()
        firstSession.close()
        firstJob.cancel()

        callLog.rows += listOf(row(2), row(3)) // arrived while the permission was gone
        val second = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.CALL_SUMMARY), second)
        assertTrue(second.isEmpty())
        assertEquals(3L, watermarks.value?.lastId)

        callLog.rows += row(4)
        changes.fire()
        assertEquals(listOf(4L), second.map { (it as PlatformNoticeEvent.Call).input.callLogId })
        job.cancel()
    }

    @Test
    fun stoppingTheCollectionStopsListeningToTheCallLog() = runTest {
        val job = collect(open(Feature.CALL_SUMMARY), mutableListOf())
        assertEquals(1, changes.registrations)
        job.cancel()
        job.join()
        assertEquals(1, changes.closed)
    }

    @Test
    fun theCallEventIdentityIsStableForTheSameRow() = runTest {
        val events = mutableListOf<PlatformNoticeEvent>()
        val job = collect(open(Feature.CALL_SUMMARY), events)
        callLog.rows += row(7)
        changes.fire()
        val again = AndroidPlatformNoticeSource(
            hub, EventIdentity(TestKeyedHasher()), { device }, SimInfoProvider { SimInfo(null, null) },
            callLog, FakeChanges(mutableListOf()), FakeWatermarkStore(mutableListOf()),
        )
        assertTrue(again.open(approval(Feature.CALL_SUMMARY)) is Outcome.Success)
        assertEquals(
            EventIdentity(TestKeyedHasher()).call(device.id, 7),
            (events.single() as PlatformNoticeEvent.Call).input.eventId,
        )
        job.cancel()
    }
}
