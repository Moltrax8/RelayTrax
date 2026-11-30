package com.moltrax.relaytrax.domain

import java.time.Instant

data class DeliveryAuthority(
    val approvalId: RecipientId,
    val approvalGeneration: Long,
    val consentGeneration: Long,
    val tokenGeneration: TokenGeneration,
    val policyVersion: Int,
) {
    init {
        require(approvalGeneration >= 1) { "approval generation starts at 1" }
        require(consentGeneration >= 1) { "consent generation starts at 1" }
        require(tokenGeneration.value >= 1) { "a delivery authority requires a token" }
        require(policyVersion >= 1) { "a delivery authority requires a policy version" }
    }
}

sealed interface AuthorityChange {
    data class ConsentChanged(val feature: Feature, val newGeneration: Long) : AuthorityChange
    data class ApprovalRevoked(val approvalId: RecipientId, val newGeneration: Long) : AuthorityChange
    data class TokenReplaced(
        val oldGeneration: TokenGeneration,
        val newGeneration: TokenGeneration,
    ) : AuthorityChange
    data class PolicyChanged(val newVersion: Int) : AuthorityChange
    data object MonitoringStopped : AuthorityChange
}

data class AuthoritySnapshot(
    val feature: Feature,
    val consent: ConsentSnapshot,
    val approval: RecipientApproval,
    val tokenGeneration: TokenGeneration,
    val monitoringState: MonitoringState,
    val monitoringStartedAt: Instant?,
    val capability: CapabilitySnapshot,
    val policyVersion: Int,
) {
    init {
        require(policyVersion >= 1) { "an authority snapshot requires a policy version" }
    }
}
