package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PolicyVersions

enum class ReadinessReason {
    ONBOARDING_INCOMPLETE,
    CONSENT_MISSING,
    POLICY_OUTDATED,
    PERMISSION_MISSING,
    PERMISSION_UNSUPPORTED,
    RECIPIENT_MISSING,
    TOKEN_MISSING,
    NOTIFICATIONS_BLOCKED,
    MONITORING_UNAVAILABLE,
}

sealed interface Readiness {
    data object Ready : Readiness
    data class Blocked(val reasons: Set<ReadinessReason>) : Readiness {
        init {
            require(reasons.isNotEmpty()) { "a blocked result needs at least one reason" }
        }
    }
}

/** Facts only; the policy decides. Anything absent is treated as unmet. */
data class ReadinessInput(
    val onboardingComplete: Boolean,
    val consents: Map<Feature, ConsentSnapshot>,
    val capabilities: Map<Feature, CapabilityResult>,
    val notificationReady: Boolean,
    val hasApprovedRecipient: Boolean,
    val hasToken: Boolean,
    val monitoringAvailable: Boolean,
)

object ReadinessPolicy {

    fun currentPolicyVersion(feature: Feature): Int = when (feature) {
        Feature.SMS_NOTICE -> PolicyVersions.SMS_NOTICE
        Feature.CALL_SUMMARY -> PolicyVersions.CALL_NOTICE
    }

    /** Lists every unmet prerequisite for [feature]; a missing fact never counts as ready. */
    fun evaluate(input: ReadinessInput, feature: Feature): Readiness {
        val consent = input.consents[feature]
        if (consent != null && consent.enabled && consent.policyVersion != currentPolicyVersion(feature)) {
            // Consent given under another policy is not consent; nothing else is meaningful.
            return Readiness.Blocked(setOf(ReadinessReason.POLICY_OUTDATED))
        }

        val reasons = linkedSetOf<ReadinessReason>()
        if (!input.onboardingComplete) reasons += ReadinessReason.ONBOARDING_INCOMPLETE
        if (consent == null || !consent.enabled) reasons += ReadinessReason.CONSENT_MISSING
        when (input.capabilities[feature]) {
            CapabilityResult.Ready -> Unit
            CapabilityResult.Unsupported -> reasons += ReadinessReason.PERMISSION_UNSUPPORTED
            CapabilityResult.Denied, CapabilityResult.Unknown, null ->
                reasons += ReadinessReason.PERMISSION_MISSING
        }
        if (!input.hasToken) reasons += ReadinessReason.TOKEN_MISSING
        if (!input.hasApprovedRecipient) reasons += ReadinessReason.RECIPIENT_MISSING
        if (!input.notificationReady) reasons += ReadinessReason.NOTIFICATIONS_BLOCKED
        if (!input.monitoringAvailable) reasons += ReadinessReason.MONITORING_UNAVAILABLE

        return if (reasons.isEmpty()) Readiness.Ready else Readiness.Blocked(reasons)
    }

    /** Monitoring may start when at least one feature is ready; reasons are the union otherwise. */
    fun evaluateAny(input: ReadinessInput): Readiness {
        val results = Feature.entries.map { evaluate(input, it) }
        if (results.any { it is Readiness.Ready }) return Readiness.Ready
        return Readiness.Blocked(
            results.filterIsInstance<Readiness.Blocked>().flatMapTo(linkedSetOf()) { it.reasons },
        )
    }
}
