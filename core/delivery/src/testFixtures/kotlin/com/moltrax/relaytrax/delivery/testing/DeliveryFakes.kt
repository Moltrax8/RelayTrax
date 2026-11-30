package com.moltrax.relaytrax.delivery.testing

import com.moltrax.relaytrax.delivery.QueueScheduler
import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.AuthoritySnapshot
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.ports.AuditEntry
import com.moltrax.relaytrax.domain.ports.AuditLog
import com.moltrax.relaytrax.domain.ports.AuthorityProvider
import com.moltrax.relaytrax.domain.ports.JitterSource
import com.moltrax.relaytrax.domain.ports.NotificationTransport
import com.moltrax.relaytrax.domain.ports.TokenAuthority
import java.time.Instant

class FixedJitter(var value: Double = 0.5) : JitterSource {
    override fun fraction(): Double = value
}

class RecordingScheduler : QueueScheduler {
    val times = mutableListOf<Instant>()
    override suspend fun scheduleAt(nextDueAt: Instant) {
        times += nextDueAt
    }
}

class RecordingAuditLog : AuditLog {
    val entries = mutableListOf<AuditEntry>()
    override suspend fun record(entry: AuditEntry): Outcome<Unit> {
        entries += entry
        return Outcome.Success(Unit)
    }
}

class FakeTokenAuthority(var generation: Long = 1) : TokenAuthority {
    override suspend fun currentGeneration(): Outcome<TokenGeneration> =
        Outcome.Success(TokenGeneration(generation))
}

/**
 * Scripted transport. Outcomes are consumed in order; [beforeSend] lets a test change the world
 * between the second authorization check and the request, which is exactly where races live.
 */
class ScriptedTransport : NotificationTransport {
    private val script = ArrayDeque<() -> SendOutcome>()
    val sent = mutableListOf<Pair<SafeNotice, ApprovedDestination>>()
    var beforeSend: suspend () -> Unit = {}

    fun reply(outcome: SendOutcome) {
        script += { outcome }
    }

    fun crash(error: Exception) {
        script += { throw error }
    }

    override suspend fun send(notice: SafeNotice, destination: ApprovedDestination): SendOutcome {
        beforeSend()
        sent += notice to destination
        return (script.removeFirstOrNull() ?: error("unexpected extra send"))()
    }
}

/** Authority that tests mutate directly; it always builds a self-consistent snapshot. */
class FakeAuthorityProvider(
    private val now: () -> Instant,
) : AuthorityProvider {
    var consent: ConsentSnapshot = ConsentSnapshot(Feature.SMS_NOTICE, true, 1, Instant.EPOCH, PolicyVersions.SMS_NOTICE)
    var tokenGeneration: Long = 1
    var monitoringState: MonitoringState = MonitoringState.ACTIVE
    var capabilityReady: Boolean = true
    var policyVersion: Int = PolicyVersions.SMS_NOTICE
    var snapshotFailure: Failure? = null
    val approvals = mutableMapOf<String, RecipientApproval>()
    var snapshotCalls = 0
        private set

    fun approve(id: String, chat: Long, generation: Long = 1) {
        approvals[id] = RecipientApproval(
            id = RecipientId(id),
            privateChatId = PrivateChatId(chat),
            displayName = id,
            username = null,
            state = ApprovalState.APPROVED,
            generation = generation,
            approvedAt = Instant.EPOCH,
            revokedAt = null,
        )
    }

    fun revoke(id: String) {
        val current = approvals.getValue(id)
        approvals[id] = current.copy(state = ApprovalState.REVOKED, generation = current.generation + 1, revokedAt = now())
    }

    override suspend fun snapshot(feature: Feature, approvalId: RecipientId): Outcome<AuthoritySnapshot> {
        snapshotCalls++
        snapshotFailure?.let { return Outcome.Failure(it) }
        val approval = approvals[approvalId.value]
            ?: return Outcome.Failure(Failure(FailureKind.NOT_FOUND, "No such recipient"))
        val status = if (capabilityReady) CapabilityStatus.READY else CapabilityStatus.DENIED
        val capability = CapabilitySnapshot(
            mapOf(
                PermissionKind.RECEIVE_SMS to status,
                PermissionKind.READ_CALL_LOG to status,
                PermissionKind.READ_PHONE_STATE to status,
            ),
            true,
            now(),
        )
        return Outcome.Success(
            AuthoritySnapshot(
                feature = feature,
                consent = consent,
                approval = approval,
                tokenGeneration = TokenGeneration(tokenGeneration),
                monitoringState = monitoringState,
                monitoringStartedAt = Instant.EPOCH,
                capability = capability,
                policyVersion = policyVersion,
            ),
        )
    }

    override suspend fun authorities(feature: Feature): Outcome<List<DeliveryAuthority>> {
        if (!consent.enabled || tokenGeneration < 1) return Outcome.Success(emptyList())
        return Outcome.Success(
            approvals.values.filter { it.state == ApprovalState.APPROVED }.map {
                DeliveryAuthority(
                    approvalId = it.id,
                    approvalGeneration = it.generation,
                    consentGeneration = consent.generation,
                    tokenGeneration = TokenGeneration(tokenGeneration),
                    policyVersion = policyVersion,
                )
            },
        )
    }
}
