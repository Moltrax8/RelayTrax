package com.moltrax.relaytrax.platform.source

import com.moltrax.relaytrax.domain.CallSummaryInput
import com.moltrax.relaytrax.domain.EventIdentity
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PlatformNoticeEvent
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SmsNoticeInput
import com.moltrax.relaytrax.domain.SourceApproval
import com.moltrax.relaytrax.domain.ports.CallLogWatermarkStore
import com.moltrax.relaytrax.domain.ports.PlatformNoticeSource
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** Where the manifest receiver hands a received SMS to whichever session is listening. */
class PlatformNoticeHub {
    private val sms = MutableSharedFlow<SmsEnvelope>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val smsEvents: SharedFlow<SmsEnvelope> = sms.asSharedFlow()

    /** Returns false when nobody is listening, so the caller can record a safe diagnostic. */
    fun publish(envelope: SmsEnvelope): Boolean = sms.subscriptionCount.value > 0 && sms.tryEmit(envelope)
}

/**
 * The Android source of new-event metadata.
 *
 * SMS events come from the manifest receiver through [PlatformNoticeHub] and carry only sender,
 * time and subscription. Call events come from the call log: opening a call session first moves
 * the watermark to the current newest row, so nothing older is ever read, and only then starts
 * listening. Repeated callbacks and multipart parts collapse into one event by `EventIdentity`.
 */
class AndroidPlatformNoticeSource(
    private val hub: PlatformNoticeHub,
    private val identity: EventIdentity,
    private val device: suspend () -> DeviceIdentity,
    private val sims: SimInfoProvider,
    private val callLog: CallLogReader,
    private val callChanges: CallLogChangeSource,
    private val watermarks: CallLogWatermarkStore,
) : PlatformNoticeSource {

    override fun open(approval: SourceApproval): Outcome<NoticeSession> = when (approval.feature) {
        Feature.SMS_NOTICE -> Outcome.Success(SmsSession())
        Feature.CALL_SUMMARY -> Outcome.Success(CallSession())
    }

    private inner class SmsSession : NoticeSession {
        private val closed = AtomicBoolean(false)
        private val seen = LinkedHashSet<String>()

        override val events: Flow<PlatformNoticeEvent> = hub.smsEvents
            .filter { !closed.get() }
            .map { toEvent(it) }
            .filter { remember(it.input.eventId.value) }

        private fun remember(id: String): Boolean {
            if (!seen.add(id)) return false
            if (seen.size > SEEN_LIMIT) seen.remove(seen.first())
            return true
        }

        override fun close() {
            closed.set(true)
        }
    }

    private suspend fun toEvent(envelope: SmsEnvelope): PlatformNoticeEvent.Sms {
        val me = device()
        val sim = sims.info(envelope.subscriptionId)
        val receivedAt = Instant.ofEpochMilli(envelope.receivedAtMillis)
        return PlatformNoticeEvent.Sms(
            SmsNoticeInput(
                eventId = identity.sms(envelope.rawSender, receivedAt, envelope.subscriptionId),
                sender = SenderInput(envelope.rawSender.filterNot { it.isISOControl() }.take(64).ifBlank { "unknown" }),
                receivedAt = receivedAt,
                subscriptionId = envelope.subscriptionId,
                simLabel = sim.label,
                simRegion = sim.region,
                deviceId = me.id,
                deviceLabel = me.label,
            ),
        )
    }

    private inner class CallSession : NoticeSession {
        private val closed = AtomicBoolean(false)

        override val events: Flow<PlatformNoticeEvent> = flow {
            // Skip everything already in the log, now and again after any permission regain.
            watermarks.advance(callLog.currentMax())
            val signal = Channel<Unit>(Channel.CONFLATED)
            val registration = callChanges.register { signal.trySend(Unit) }
            var lastEmitted = watermarks.read()?.lastId ?: 0L
            try {
                signal.trySend(Unit)
                for (ignored in signal) {
                    if (closed.get()) break
                    val after = maxOf(lastEmitted, watermarks.read()?.lastId ?: 0L)
                    for (row in callLog.rowsAfter(after, CALL_BATCH)) {
                        lastEmitted = maxOf(lastEmitted, row.id)
                        emit(toCallEvent(row))
                    }
                }
            } finally {
                registration.close()
                signal.close()
            }
        }

        override fun close() {
            closed.set(true)
        }
    }

    private val callEvents = CallEventFactory(identity, device)

    private suspend fun toCallEvent(row: CallLogRow): PlatformNoticeEvent.Call =
        PlatformNoticeEvent.Call(callEvents.create(row))

    private companion object {
        const val SEEN_LIMIT = 256
        const val CALL_BATCH = 50
    }
}

/** Builds the call event for a log row; the source and the degraded-mode reconciler share it. */
class CallEventFactory(
    private val identity: EventIdentity,
    private val device: suspend () -> DeviceIdentity,
) {
    suspend fun create(row: CallLogRow): CallSummaryInput {
        val me = device()
        return CallSummaryInput(
            eventId = identity.call(me.id, row.id),
            callLogId = row.id,
            platformCategory = row.type,
            numberRaw = row.number,
            contactLabel = row.cachedName,
            startedAt = Instant.ofEpochMilli(row.dateMillis),
            durationSeconds = row.durationSeconds,
            subscriptionId = null,
            simLabel = null,
            deviceId = me.id,
            deviceLabel = me.label,
        )
    }
}
