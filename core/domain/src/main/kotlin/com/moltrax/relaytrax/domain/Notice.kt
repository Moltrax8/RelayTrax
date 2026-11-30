package com.moltrax.relaytrax.domain

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * What the platform tells us about a new SMS. There is deliberately no body, text or OTP
 * slot: the app never receives the message content on this path.
 */
data class SmsNoticeInput(
    val eventId: EventId,
    val sender: SenderInput,
    val receivedAt: Instant,
    val subscriptionId: Int?,
    val simLabel: String?,
    val simRegion: String?,
    val deviceId: DeviceId,
    val deviceLabel: String,
) {
    init {
        simLabel?.let { Validation.requireBounded(it, 1, 64, "simLabel") }
        simRegion?.let { require(Validation.isIsoRegion(it)) { "SIM region must be ISO 3166-1 alpha-2" } }
        Validation.requireBounded(deviceLabel, 1, Limits.DEVICE_LABEL_MAX, "deviceLabel")
        subscriptionId?.let { require(it >= 1) { "subscription id must be positive" } }
    }
}

data class SmsNoticeContext(
    val consent: ConsentSnapshot,
    val capability: CapabilitySnapshot,
    val monitoringState: MonitoringState,
    val monitoringStartedAt: Instant?,
    /** The current `PolicyVersions.SMS_NOTICE`. */
    val policyVersion: Int,
    /** Feature-level `max(consent.grantedAt, monitoringStartedAt)`; each rule's `enabledAt` also applies. */
    val activationBoundary: Instant,
    val now: Instant,
    val includeSim: Boolean,
    val phoneRegion: String?,
)

enum class DenialReason {
    NO_CONSENT, POLICY_OUTDATED, NO_CAPABILITY, NOTIFICATION_UNAVAILABLE,
    MONITORING_UNAVAILABLE, NO_RECIPIENT, NO_TOKEN, INACTIVE, HISTORICAL,
    NO_RULE_MATCH, RULE_DISABLED, AMBIGUOUS_SENDER, UNSUPPORTED_CATEGORY,
    INVALID_INPUT, FUTURE_EVENT, UNKNOWN,
}

sealed interface NoticeDecision {
    data class Allowed(val notice: SafeNotice) : NoticeDecision
    data class Denied(val reason: DenialReason) : NoticeDecision
}

/** What a platform source is allowed to be opened for. */
data class SourceApproval(
    val feature: Feature,
    val consentGeneration: Long,
    val capability: CapabilitySnapshot,
)

interface NoticeSession {
    val events: Flow<PlatformNoticeEvent>

    /** Idempotent. */
    fun close()
}

sealed interface PlatformNoticeEvent {
    data class Sms(val input: SmsNoticeInput) : PlatformNoticeEvent
    data class Call(val input: CallSummaryInput) : PlatformNoticeEvent
}
