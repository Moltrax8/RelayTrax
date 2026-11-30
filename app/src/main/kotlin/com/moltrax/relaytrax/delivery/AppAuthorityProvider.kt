package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.AuthoritySnapshot
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.policy.ReadinessPolicy
import com.moltrax.relaytrax.domain.ports.AuthorityProvider
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.MonitoringController
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.TokenAuthority
import kotlinx.coroutines.flow.first

/**
 * Reads the current local authority fresh on every call: consent, approval, token generation,
 * monitoring state and permissions. Nothing is cached, so a revoke or a stop is seen by the very
 * next check.
 */
class AppAuthorityProvider(
    private val consent: ConsentStore,
    private val recipients: RecipientStore,
    private val tokens: TokenAuthority,
    private val monitoring: MonitoringController,
    private val probe: PermissionProbe,
) : AuthorityProvider {

    override suspend fun snapshot(feature: Feature, approvalId: RecipientId): Outcome<AuthoritySnapshot> {
        val approval = recipients.list().firstOrNull { it.id == approvalId }
            ?: return Outcome.Failure(Failure(FailureKind.NOT_FOUND, "That recipient does not exist"))
        val token = when (val generation = tokens.currentGeneration()) {
            is Outcome.Failure -> return generation
            is Outcome.Success -> generation.value
        }
        val status = monitoring.observe().first()
        return Outcome.Success(
            AuthoritySnapshot(
                feature = feature,
                consent = consent.get(feature),
                approval = approval,
                tokenGeneration = token,
                monitoringState = status.state,
                monitoringStartedAt = status.startedAt,
                capability = probe.snapshot(),
                policyVersion = ReadinessPolicy.currentPolicyVersion(feature),
            ),
        )
    }

    override suspend fun authorities(feature: Feature): Outcome<List<DeliveryAuthority>> {
        val current = consent.get(feature)
        if (!current.enabled) return Outcome.Success(emptyList())
        val token = when (val generation = tokens.currentGeneration()) {
            is Outcome.Failure -> return generation
            is Outcome.Success -> generation.value
        }
        if (token.value < 1) return Outcome.Success(emptyList())
        val policy = ReadinessPolicy.currentPolicyVersion(feature)
        return Outcome.Success(
            recipients.list().filter { it.state == ApprovalState.APPROVED }.map {
                DeliveryAuthority(
                    approvalId = it.id,
                    approvalGeneration = it.generation,
                    consentGeneration = current.generation,
                    tokenGeneration = token,
                    policyVersion = policy,
                )
            },
        )
    }
}
