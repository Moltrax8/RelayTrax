package com.moltrax.relaytrax.domain

import java.time.Instant

/** The newest call-log row already seen. `(0, EPOCH)` means the log was empty at activation. */
data class CallLogWatermark(val lastId: Long, val lastDate: Instant) {
    init {
        require(lastId >= 0) { "watermark id must not be negative" }
    }
}

/**
 * What the platform tells us about one completed call.
 *
 * [durationSeconds] null means unavailable and 0 means a measured zero; the two are never
 * merged. Number, contact and SIM are raw platform values; the policy drops any the user has
 * not approved before a notice is built.
 */
data class CallSummaryInput(
    val eventId: EventId,
    /** Android `CallLog.Calls._ID`; needed to prove the call is newer than the watermark. */
    val callLogId: Long,
    val platformCategory: Int,
    val numberRaw: String?,
    val contactLabel: String?,
    val startedAt: Instant,
    val durationSeconds: Long?,
    val subscriptionId: Int?,
    val simLabel: String?,
    val deviceId: DeviceId,
    val deviceLabel: String,
) {
    init {
        require(callLogId >= 1) { "call log id must be positive" }
        require(durationSeconds == null || durationSeconds >= 0) { "duration must not be negative" }
        Validation.requireBounded(deviceLabel, 1, Limits.DEVICE_LABEL_MAX, "deviceLabel")
    }
}

data class CallNoticeContext(
    val consent: ConsentSnapshot,
    val capability: CapabilitySnapshot,
    val monitoringState: MonitoringState,
    val monitoringStartedAt: Instant?,
    /** The current `PolicyVersions.CALL_NOTICE`. */
    val policyVersion: Int,
    /** `max(consent.grantedAt, monitoringStartedAt)`. */
    val activationBoundary: Instant,
    /** Null means the feature was never initialized; the policy then denies. */
    val watermark: CallLogWatermark?,
    val now: Instant,
    /** Computed by `CallFieldPolicy` from settings, capability and what the event supplied. */
    val allowedFields: Set<CallField>,
    /** Categories the user opted into. Empty until they do. */
    val enabledCategories: Set<CallKind>,
)
