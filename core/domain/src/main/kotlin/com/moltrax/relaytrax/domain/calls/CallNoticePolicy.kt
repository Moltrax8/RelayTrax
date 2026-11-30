package com.moltrax.relaytrax.domain.calls

import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallNoticeContext
import com.moltrax.relaytrax.domain.CallSummaryInput
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.DenialReason
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.NoticeDecision
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator
import java.time.Duration

/**
 * Pure, default-deny decision for one completed call.
 *
 * Allowed only for a new call, of a category the user opted into, under current consent and a
 * healthy capability and monitor, with a watermark recorded. Only approved fields leave this
 * function; everything else is dropped here, not later.
 */
object CallNoticePolicy {

    private val MAX_FUTURE_SKEW: Duration = Duration.ofMinutes(5)

    fun evaluate(input: CallSummaryInput, context: CallNoticeContext): NoticeDecision {
        val consent = context.consent
        val grantedAt = consent.grantedAt
        if (!consent.enabled || grantedAt == null) return deny(DenialReason.NO_CONSENT)
        if (consent.policyVersion != context.policyVersion) return deny(DenialReason.POLICY_OUTDATED)

        if (CapabilityEvaluator.evaluate(context.capability, Feature.CALL_SUMMARY) != CapabilityResult.Ready) {
            return deny(DenialReason.NO_CAPABILITY)
        }
        if (!context.capability.notificationReady) return deny(DenialReason.NOTIFICATION_UNAVAILABLE)

        when (context.monitoringState) {
            MonitoringState.ACTIVE, MonitoringState.DEGRADED -> Unit
            MonitoringState.INACTIVE, MonitoringState.STOPPING -> return deny(DenialReason.INACTIVE)
            MonitoringState.STARTING, MonitoringState.BLOCKED -> return deny(DenialReason.MONITORING_UNAVAILABLE)
        }
        val monitoringStartedAt = context.monitoringStartedAt ?: return deny(DenialReason.MONITORING_UNAVAILABLE)

        val kind = when (val category = CallCategoryMapper.map(input.platformCategory)) {
            is CategoryResult.Unsupported -> return deny(DenialReason.UNSUPPORTED_CATEGORY)
            is CategoryResult.Supported -> category.kind
        }
        if (kind !in context.enabledCategories) return deny(DenialReason.NO_RULE_MATCH)

        // No watermark means nothing recorded where "new" starts, so nothing can be new.
        val watermark = context.watermark ?: return deny(DenialReason.MONITORING_UNAVAILABLE)

        if (input.startedAt.isAfter(context.now.plus(MAX_FUTURE_SKEW))) return deny(DenialReason.FUTURE_EVENT)
        if (input.callLogId <= watermark.lastId || !input.startedAt.isAfter(watermark.lastDate)) {
            return deny(DenialReason.HISTORICAL)
        }
        val boundary = maxOf(grantedAt, monitoringStartedAt, context.activationBoundary)
        if (!input.startedAt.isAfter(boundary)) return deny(DenialReason.HISTORICAL)

        val allowed = context.allowedFields + CallField.CATEGORY
        val fields = CallFields(
            kind = kind,
            durationSeconds = input.durationSeconds.takeIf { CallField.DURATION in allowed },
            contactLabel = clean(input.contactLabel, 128).takeIf { CallField.CONTACT in allowed },
            simLabel = clean(input.simLabel, 64).takeIf { CallField.SIM in allowed },
            number = clean(input.numberRaw, 128).takeIf { CallField.NUMBER in allowed },
            includedFields = allowed,
        )
        return NoticeDecision.Allowed(
            SafeNotice(
                eventId = input.eventId,
                deviceId = input.deviceId,
                deviceLabel = input.deviceLabel,
                feature = Feature.CALL_SUMMARY,
                occurredAt = input.startedAt,
                approvedFields = fields,
                policyVersion = context.policyVersion,
            ),
        )
    }

    /** Drops control characters and bounds length; an empty result means the value is unavailable. */
    private fun clean(value: String?, max: Int): String? =
        value?.filterNot { it.isISOControl() }?.trim()?.take(max)?.ifEmpty { null }

    private fun deny(reason: DenialReason): NoticeDecision = NoticeDecision.Denied(reason)
}
