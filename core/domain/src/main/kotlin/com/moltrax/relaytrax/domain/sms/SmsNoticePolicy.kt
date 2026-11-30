package com.moltrax.relaytrax.domain.sms

import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.DenialReason
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.NoticeDecision
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.SmsNoticeContext
import com.moltrax.relaytrax.domain.SmsNoticeInput
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator
import java.time.Duration

/**
 * Pure, default-deny decision for one new SMS.
 *
 * An event is allowed only when consent is current, the capability and monitoring are healthy,
 * the event is newer than every activation boundary, and an enabled rule matches the sender
 * exactly. Anything unknown, missing or ambiguous is a denial, never a guess.
 */
object SmsNoticePolicy {

    private val MAX_FUTURE_SKEW: Duration = Duration.ofMinutes(5)

    fun evaluate(input: SmsNoticeInput, rules: List<SenderRule>, context: SmsNoticeContext): NoticeDecision {
        val consent = context.consent
        if (!consent.enabled || consent.grantedAt == null) return deny(DenialReason.NO_CONSENT)
        if (consent.policyVersion != context.policyVersion) return deny(DenialReason.POLICY_OUTDATED)

        if (CapabilityEvaluator.evaluate(context.capability, Feature.SMS_NOTICE) != CapabilityResult.Ready) {
            return deny(DenialReason.NO_CAPABILITY)
        }
        if (!context.capability.notificationReady) return deny(DenialReason.NOTIFICATION_UNAVAILABLE)

        when (context.monitoringState) {
            MonitoringState.ACTIVE, MonitoringState.DEGRADED -> Unit
            MonitoringState.INACTIVE, MonitoringState.STOPPING -> return deny(DenialReason.INACTIVE)
            MonitoringState.STARTING, MonitoringState.BLOCKED -> return deny(DenialReason.MONITORING_UNAVAILABLE)
        }
        val monitoringStartedAt = context.monitoringStartedAt ?: return deny(DenialReason.MONITORING_UNAVAILABLE)

        if (input.receivedAt.isAfter(context.now.plus(MAX_FUTURE_SKEW))) return deny(DenialReason.FUTURE_EVENT)
        if (rules.isEmpty()) return deny(DenialReason.NO_RULE_MATCH)

        val featureBoundary = maxOf(consent.grantedAt, monitoringStartedAt, context.activationBoundary)
        val region = context.phoneRegion ?: input.simRegion

        var ambiguous = false
        var sawHistorical = false
        var sawDisabled = false
        for (rule in rules.sortedBy { it.id.value }) {
            when (val matched = matches(rule.key, input.sender, region)) {
                Match.NONE -> continue
                Match.AMBIGUOUS -> { ambiguous = true; continue }
                Match.EXACT -> Unit
            }
            if (!simApplies(rule, input)) continue
            if (!rule.enabled) { sawDisabled = true; continue }
            val enabledAt = rule.enabledAt ?: return deny(DenialReason.INVALID_INPUT)
            val effective = maxOf(featureBoundary, enabledAt)
            if (!input.receivedAt.isAfter(effective)) { sawHistorical = true; continue }
            return NoticeDecision.Allowed(buildNotice(rule, input, context))
        }

        return deny(
            when {
                sawHistorical -> DenialReason.HISTORICAL
                sawDisabled -> DenialReason.RULE_DISABLED
                ambiguous -> DenialReason.AMBIGUOUS_SENDER
                else -> DenialReason.NO_RULE_MATCH
            },
        )
    }

    private enum class Match { EXACT, NONE, AMBIGUOUS }

    /** The rule's own kind drives normalization; `AUTO` is never used for matching. */
    private fun matches(key: SenderKey, sender: SenderInput, region: String?): Match {
        val normalized: Outcome<SenderKey> = when (key.kind) {
            SenderKeyKind.E164 -> {
                val raw = sender.raw.trim()
                if (!raw.startsWith("+") && region == null) return Match.AMBIGUOUS
                SenderNormalizer.phone(raw, region)
            }
            SenderKeyKind.SHORT_CODE -> SenderNormalizer.shortCode(sender.raw)
            SenderKeyKind.ALPHANUMERIC -> SenderNormalizer.alphanumeric(sender.raw)
        }
        return when (normalized) {
            is Outcome.Failure -> Match.NONE
            is Outcome.Success ->
                if (normalized.value.kind == key.kind && normalized.value.canonical == key.canonical) Match.EXACT else Match.NONE
        }
    }

    private fun simApplies(rule: SenderRule, input: SmsNoticeInput): Boolean =
        rule.simScope == "*" || (input.subscriptionId != null && rule.simScope == input.subscriptionId.toString())

    private fun buildNotice(rule: SenderRule, input: SmsNoticeInput, context: SmsNoticeContext): SafeNotice =
        SafeNotice(
            eventId = input.eventId,
            deviceId = input.deviceId,
            deviceLabel = input.deviceLabel,
            feature = Feature.SMS_NOTICE,
            occurredAt = input.receivedAt,
            approvedFields = SmsFields(
                ruleLabel = rule.label,
                simLabel = if (context.includeSim) input.simLabel else null,
                simIncluded = context.includeSim,
            ),
            policyVersion = context.policyVersion,
        )

    private fun deny(reason: DenialReason): NoticeDecision = NoticeDecision.Denied(reason)
}
