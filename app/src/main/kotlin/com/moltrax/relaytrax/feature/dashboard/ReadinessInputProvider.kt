package com.moltrax.relaytrax.feature.dashboard

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator
import com.moltrax.relaytrax.domain.policy.ReadinessInput
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.SettingsStore

fun interface ReadinessInputProvider {
    suspend fun current(): ReadinessInput
}

/**
 * Collects the facts [com.moltrax.relaytrax.domain.policy.ReadinessPolicy] needs.
 *
 * [hasToken] is injected because the token authority arrives in P03; until then it reports
 * false and monitoring stays blocked.
 */
class AppReadinessInputProvider(
    private val settings: SettingsStore,
    private val consent: ConsentStore,
    private val recipients: RecipientStore,
    private val probe: PermissionProbe,
    private val hasToken: suspend () -> Boolean,
) : ReadinessInputProvider {

    override suspend fun current(): ReadinessInput {
        val snapshot = probe.snapshot()
        return ReadinessInput(
            onboardingComplete = settings.get().onboardingCompletedAt != null,
            consents = Feature.entries.associateWith { consent.get(it) },
            capabilities = Feature.entries.associateWith { CapabilityEvaluator.evaluate(snapshot, it) },
            notificationReady = snapshot.notificationReady,
            hasApprovedRecipient = recipients.list().any { it.state == ApprovalState.APPROVED },
            hasToken = hasToken(),
            monitoringAvailable = true,
        )
    }
}
