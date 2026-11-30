package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.NotificationTransport
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.TokenAuthority

/**
 * Sends one fixed, fictional notice to prove the path works. It never touches real SMS or
 * call data, and it is refused unless the recipient is currently approved under the current
 * token generation.
 */
class SyntheticTestUseCase(
    private val transport: NotificationTransport,
    private val recipients: RecipientStore,
    private val tokens: TokenAuthority,
    private val settings: SettingsStore,
    private val clock: Clock,
) {
    suspend fun run(destination: ApprovedDestination): SendOutcome {
        val approval = recipients.list().firstOrNull { it.id == destination.approvalId }
        val allowed = DestinationPolicy.check(approval, destination.generation)
        if (allowed is Outcome.Failure) return SendOutcome.Permanent(allowed.failure)

        val generation = when (val current = tokens.currentGeneration()) {
            is Outcome.Failure -> return SendOutcome.Permanent(current.failure)
            is Outcome.Success -> current.value
        }
        if (generation.value < 1 || generation != destination.expectedTokenGeneration) {
            return SendOutcome.Permanent(
                Failure(FailureKind.CONFLICT, "The bot token changed after this recipient was approved"),
            )
        }

        val current = settings.get()
        val now = clock.now()
        val notice = SafeNotice(
            eventId = EventId("synthetic-test-${now.toEpochMilli()}"),
            deviceId = current.deviceId,
            deviceLabel = current.deviceLabel,
            feature = Feature.SMS_NOTICE,
            occurredAt = now,
            approvedFields = SmsFields("Synthetic test - not a real message", null, false),
            policyVersion = PolicyVersions.SMS_NOTICE,
        )
        return transport.send(notice, destination)
    }
}
