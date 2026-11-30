package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.AuthoritySnapshot
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DenialReason
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator

sealed interface AuthorizationDecision {
    data object Allowed : AuthorizationDecision
    data class Denied(val reason: DenialReason) : AuthorizationDecision
}

/**
 * Is this row still allowed to be sent right now? Checked at dequeue and again immediately
 * before dispatch. Anything that does not match exactly is a denial.
 */
object DeliveryAuthorization {

    fun check(record: DeliveryRecord, current: AuthoritySnapshot): AuthorizationDecision {
        if (record.feature != current.feature) return denied(DenialReason.UNKNOWN)

        val consent = current.consent
        if (!consent.enabled || consent.feature != record.feature || consent.generation != record.consentGeneration) {
            return denied(DenialReason.NO_CONSENT)
        }
        if (record.policyVersion != current.policyVersion || consent.policyVersion != current.policyVersion) {
            return denied(DenialReason.POLICY_OUTDATED)
        }

        val approval = current.approval
        if (approval.id != record.approvalId ||
            approval.state != ApprovalState.APPROVED ||
            approval.generation != record.approvalGeneration
        ) {
            return denied(DenialReason.NO_RECIPIENT)
        }

        if (current.tokenGeneration.value < 1 || current.tokenGeneration != record.tokenGeneration) {
            return denied(DenialReason.NO_TOKEN)
        }

        if (CapabilityEvaluator.evaluate(current.capability, record.feature) != CapabilityResult.Ready) {
            return denied(DenialReason.NO_CAPABILITY)
        }
        return when (current.monitoringState) {
            // DEGRADED is fine here because this feature's own capability was just verified.
            MonitoringState.ACTIVE, MonitoringState.DEGRADED -> AuthorizationDecision.Allowed
            MonitoringState.INACTIVE, MonitoringState.STOPPING -> denied(DenialReason.INACTIVE)
            MonitoringState.STARTING, MonitoringState.BLOCKED -> denied(DenialReason.MONITORING_UNAVAILABLE)
        }
    }

    private fun denied(reason: DenialReason): AuthorizationDecision = AuthorizationDecision.Denied(reason)
}
