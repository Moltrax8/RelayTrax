package com.moltrax.relaytrax.lifecycle

import com.moltrax.relaytrax.delivery.DeliveryCoordinator
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallLogWatermark
import com.moltrax.relaytrax.domain.CallNoticeContext
import com.moltrax.relaytrax.domain.CallSummaryInput
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.MonitoringStatus
import com.moltrax.relaytrax.domain.NoticeDecision
import com.moltrax.relaytrax.domain.NoticeSession
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PlatformNoticeEvent
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SmsNoticeContext
import com.moltrax.relaytrax.domain.SmsNoticeInput
import com.moltrax.relaytrax.domain.calls.CallFieldPolicy
import com.moltrax.relaytrax.domain.calls.CallNoticePolicy
import com.moltrax.relaytrax.domain.ports.CallLogWatermarkStore
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.SmsRuleStore
import com.moltrax.relaytrax.domain.sms.SmsNoticePolicy
import com.moltrax.relaytrax.platform.monitoring.SessionHost
import com.moltrax.relaytrax.platform.source.CallEventFactory
import com.moltrax.relaytrax.platform.source.CallLogReader
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Keeps the 15-minute call-log reconciliation scheduled only while it is needed. */
interface ReconciliationScheduler {
    fun schedule()
    fun cancel()
}

/**
 * Turns platform events into queued notices, and only through the policies.
 *
 * An event is evaluated by the SMS or call policy against live consent, permissions and monitoring
 * state, and only an allowed result becomes a `SafeNotice` that goes to the delivery coordinator,
 * which fans it out in one transaction. A rejected fan-out is recorded with its typed reason and is
 * never retried here. Nothing in this class talks to the network or writes a delivery row.
 */
class MonitoringComposition(
    private val scope: CoroutineScope,
    private val monitoring: MonitoringController,
    private val consent: ConsentStore,
    private val settings: SettingsStore,
    private val smsRules: SmsRuleStore,
    private val probe: PermissionProbe,
    private val watermarks: CallLogWatermarkStore,
    private val coordinator: DeliveryCoordinator,
    private val callEvents: CallEventFactory,
    private val clock: Clock,
    private val diagnostics: DiagnosticsLog,
    private val reconciliation: ReconciliationScheduler,
    private val sdkInt: Int,
) : SessionHost {

    private val jobs = linkedMapOf<Feature, Job>()
    private val attached = linkedMapOf<Feature, NoticeSession>()
    private var statusWatcher: Job? = null

    /** Starts following the monitoring state to schedule the degraded-mode call reconciliation. */
    fun start() {
        if (statusWatcher?.isActive == true) return
        statusWatcher = scope.launch {
            monitoring.observe().collect { status ->
                val degradedCalls = status.state == MonitoringState.DEGRADED && sdkInt >= API_DATA_SYNC_LIMITED
                if (degradedCalls) reconciliation.schedule() else reconciliation.cancel()
            }
        }
    }

    @Synchronized
    override fun attach(sessions: Map<Feature, NoticeSession>) {
        for (feature in jobs.keys.toList()) {
            if (feature !in sessions) {
                jobs.remove(feature)?.cancel()
                attached.remove(feature)
            }
        }
        for ((feature, session) in sessions) {
            if (attached[feature] === session && jobs[feature]?.isActive == true) continue
            jobs[feature]?.cancel()
            attached[feature] = session
            // Undispatched, so the collector is subscribed before attach returns and an event
            // published right afterwards (for example a broadcast that woke the process) is not missed.
            jobs[feature] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.events.collect { handle(it) }
            }
        }
    }

    @Synchronized
    override fun detach() {
        jobs.values.forEach(Job::cancel)
        jobs.clear()
        attached.clear()
    }

    private suspend fun handle(event: PlatformNoticeEvent) {
        try {
            when (event) {
                is PlatformNoticeEvent.Sms -> processSms(event.input)
                is PlatformNoticeEvent.Call -> processCall(event.input)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            diagnostics.record("pipeline.error")
        }
    }

    suspend fun processSms(input: SmsNoticeInput) {
        val status = monitoring.observe().first()
        val current = settings.get()
        val granted = consent.get(Feature.SMS_NOTICE)
        val context = SmsNoticeContext(
            consent = granted,
            capability = probe.snapshot(),
            monitoringState = status.state,
            monitoringStartedAt = status.startedAt,
            policyVersion = PolicyVersions.SMS_NOTICE,
            activationBoundary = boundary(granted.grantedAt, status),
            now = clock.now(),
            includeSim = current.smsIncludeSim,
            phoneRegion = current.phoneRegion,
        )
        enqueue(SmsNoticePolicy.evaluate(input, smsRules.list(), context), "sms")
    }

    /** Evaluates one call and always moves the watermark past it unless storage failed. */
    suspend fun processCall(input: CallSummaryInput) {
        val status = monitoring.observe().first()
        val current = settings.get()
        val granted = consent.get(Feature.CALL_SUMMARY)
        val capability = probe.snapshot()
        val context = CallNoticeContext(
            consent = granted,
            capability = capability,
            monitoringState = status.state,
            monitoringStartedAt = status.startedAt,
            policyVersion = PolicyVersions.CALL_NOTICE,
            activationBoundary = boundary(granted.grantedAt, status),
            watermark = watermarks.read(),
            now = clock.now(),
            allowedFields = CallFieldPolicy.allowedFields(
                granted, capability, current.callFields, CallFieldPolicy.availableFor(capability),
            ) + CallField.CATEGORY,
            enabledCategories = current.callCategories,
        )
        val stored = enqueue(CallNoticePolicy.evaluate(input, context), "call")
        // Only an infrastructure failure keeps the row eligible to be read again.
        if (stored) watermarks.advance(CallLogWatermark(input.callLogId, input.startedAt))
    }

    /**
     * The degraded-mode path for Android 14 and later, where the foreground service may be
     * stopped. It reads only rows above the persisted watermark, in a bounded batch, and uses the
     * same policy and queue path. It does nothing unless monitoring is running and the call
     * feature is on, so a user stop or a readiness failure ends it.
     */
    suspend fun reconcileCalls(reader: CallLogReader): Outcome<Int> {
        val status = monitoring.observe().first()
        if (status.state != MonitoringState.DEGRADED && status.state != MonitoringState.ACTIVE) return Outcome.Success(0)
        if (!consent.get(Feature.CALL_SUMMARY).enabled) return Outcome.Success(0)
        val mark = watermarks.read() ?: return Outcome.Success(0)
        var processed = 0
        for (row in reader.rowsAfter(mark.lastId, RECONCILE_BATCH)) {
            processCall(callEvents.create(row))
            processed++
        }
        return Outcome.Success(processed)
    }

    /** Returns false only when queueing failed for an infrastructure reason. */
    private suspend fun enqueue(decision: NoticeDecision, kind: String): Boolean {
        when (decision) {
            is NoticeDecision.Denied -> {
                diagnostics.record("$kind.denied.${decision.reason.name}")
                return true
            }
            is NoticeDecision.Allowed -> return enqueueNotice(decision.notice, kind)
        }
    }

    private suspend fun enqueueNotice(notice: SafeNotice, kind: String): Boolean =
        when (val result = coordinator.enqueue(notice)) {
            is Outcome.Failure -> {
                diagnostics.record("$kind.enqueue.storage")
                false
            }
            is Outcome.Success -> {
                val fanout = result.value
                if (fanout is FanoutResult.Rejected) {
                    // A typed rejection is final here: CONFLICT is never re-enqueued and NO_RECIPIENT waits for a change.
                    diagnostics.record("$kind.rejected.${fanout.failure.kind.name}")
                }
                true
            }
        }

    private fun boundary(grantedAt: Instant?, status: MonitoringStatus): Instant {
        val started = status.startedAt ?: return Instant.MAX
        return maxOf(grantedAt ?: return Instant.MAX, started)
    }

    private companion object {
        const val API_DATA_SYNC_LIMITED = 34
        const val RECONCILE_BATCH = 50
    }
}
