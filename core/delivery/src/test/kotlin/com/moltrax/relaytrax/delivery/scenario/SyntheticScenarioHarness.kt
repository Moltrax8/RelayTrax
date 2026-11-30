package com.moltrax.relaytrax.delivery.scenario

import com.moltrax.relaytrax.delivery.DeliveryCoordinator
import com.moltrax.relaytrax.delivery.DeliveryRunner
import com.moltrax.relaytrax.delivery.RetryPolicy
import com.moltrax.relaytrax.delivery.testing.FakeAuthorityProvider
import com.moltrax.relaytrax.delivery.testing.FakeTokenAuthority
import com.moltrax.relaytrax.delivery.testing.FixedJitter
import com.moltrax.relaytrax.delivery.testing.InMemoryDeliveryRepository
import com.moltrax.relaytrax.delivery.testing.InMemoryEventRepository
import com.moltrax.relaytrax.delivery.testing.RecordingAuditLog
import com.moltrax.relaytrax.delivery.testing.RecordingScheduler
import com.moltrax.relaytrax.delivery.testing.ScriptedTransport
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.DenialReason
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.NoticeDecision
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.SmsNoticeContext
import com.moltrax.relaytrax.domain.SmsNoticeInput
import com.moltrax.relaytrax.domain.format.NoticeFormatter
import com.moltrax.relaytrax.domain.sms.SmsNoticePolicy
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/**
 * Runs one SMS scenario through the real policy, coordinator, runner and state machine with a fake
 * clock and a scripted transport. Nothing is real: no network, no phone, no message text.
 */
class SyntheticScenarioHarness {

    private val clock = FixedClock(Instant.parse("2026-01-01T12:00:00Z"))
    private val events = InMemoryEventRepository()
    private val repository = InMemoryDeliveryRepository(events, clock)
    private val authority = FakeAuthorityProvider { clock.now() }
    private val transport = ScriptedTransport()
    private val coordinator = DeliveryCoordinator(
        repository, authority, FakeTokenAuthority(1), RecordingAuditLog(), RecordingScheduler(), clock,
    )
    private val runner = DeliveryRunner(
        repository, events, authority, transport, RetryPolicy(FixedJitter(0.5)), clock, SequenceIdFactory("lease"),
    )
    private val grantedAt = clock.now().minus(Duration.ofHours(1))
    private var consentEnabled = true

    init {
        authority.approve("r1", chat = 111)
        authority.approve("r2", chat = 222)
    }

    fun run(case: SyntheticCase): ScenarioResult {
        val scenario = SCENARIOS[case.scenario] ?: return ScenarioResult(case.id, false, "Unknown scenario")
        return try {
            kotlinx.coroutines.runBlocking { scenario(this@SyntheticScenarioHarness) }
            ScenarioResult(case.id, true, null)
        } catch (error: AssertionError) {
            ScenarioResult(case.id, false, (error.message ?: "Assertion failed").take(256).ifBlank { "Assertion failed" })
        } catch (error: RuntimeException) {
            ScenarioResult(case.id, false, "Unexpected ${error.javaClass.simpleName}")
        }
    }

    private fun check(condition: Boolean, message: String) {
        if (!condition) throw AssertionError(message)
    }

    private fun rule() = SenderRule(
        RuleId("rule-bank"), SenderKey(SenderKeyKind.SHORT_CODE, "12345", null), "Bank", true, "*",
        grantedAt, grantedAt, grantedAt,
    )

    private fun decide(sender: String): NoticeDecision {
        val input = SmsNoticeInput(
            EventId("event-$sender"), SenderInput(sender), clock.now().minus(Duration.ofMinutes(1)), null, null, "US",
            DeviceId("device"), "Test phone",
        )
        val permissions = mapOf(
            PermissionKind.RECEIVE_SMS to CapabilityStatus.READY,
            PermissionKind.READ_CALL_LOG to CapabilityStatus.READY,
            PermissionKind.READ_PHONE_STATE to CapabilityStatus.READY,
        )
        val context = SmsNoticeContext(
            ConsentSnapshot(Feature.SMS_NOTICE, consentEnabled, 1, grantedAt.takeIf { consentEnabled }, PolicyVersions.SMS_NOTICE),
            CapabilitySnapshot(permissions, true, clock.now()),
            MonitoringState.ACTIVE, grantedAt, PolicyVersions.SMS_NOTICE, grantedAt, clock.now(), false, "US",
        )
        return SmsNoticePolicy.evaluate(input, listOf(rule()), context)
    }

    private suspend fun enqueueAllowed(sender: String = "12345"): SafeNotice {
        val decision = decide(sender)
        check(decision is NoticeDecision.Allowed, "expected the notice to be allowed, got $decision")
        val notice = (decision as NoticeDecision.Allowed).notice
        check(coordinator.enqueue(notice) is Outcome.Success, "enqueue failed")
        return notice
    }

    private fun states() = repository.all.map { it.state }

    private companion object {
        val SCENARIOS: Map<String, suspend SyntheticScenarioHarness.() -> Unit> = mapOf(
            "offline-queue-then-acknowledged-send" to { offlineThenSent() },
            "unknown-sender-is-denied" to { unknownSender() },
            "withdrawn-consent-is-denied" to { withdrawnConsent() },
            "revoked-recipient-is-never-sent-to" to { revokedRecipient() },
            "stopping-cancels-everything-queued" to { stopped() },
        )
    }

    private suspend fun offlineThenSent() {
        val notice = enqueueAllowed()
        repeat(2) { transport.reply(SendOutcome.Retryable(Failure(FailureKind.TRANSIENT_NETWORK, "offline"), null)) }
        val offline = runner.runBatch()
        check(offline.retrying == 2 && offline.sent == 0, "offline attempt should leave both queued for retry")
        check(states().all { it == DeliveryState.RETRYING }, "both deliveries should be RETRYING")

        clock.instant = clock.instant.plus(Duration.ofHours(2))
        transport.reply(SendOutcome.Sent("m1"))
        transport.reply(SendOutcome.Sent("m2"))
        val online = runner.runBatch()
        check(online.sent == 2, "both deliveries should be acknowledged")
        check(states().all { it == DeliveryState.SENT }, "both deliveries should be SENT")

        val text = (NoticeFormatter.format(notice, ZoneOffset.UTC) as Outcome.Success).value
        check(text.contains("Bank") && text.contains("Message content: withheld"), "notice must name the rule and withhold content")
        check(transport.sent.map { it.second.chatId.value }.toSet() == setOf(111L, 222L), "only approved chats receive it")
    }

    private suspend fun unknownSender() {
        val decision = decide("99999")
        check(decision is NoticeDecision.Denied && decision.reason == DenialReason.NO_RULE_MATCH, "unknown sender must be denied")
        check(repository.all.isEmpty() && transport.sent.isEmpty(), "nothing may be queued or sent")
    }

    private suspend fun withdrawnConsent() {
        consentEnabled = false
        val decision = decide("12345")
        check(decision is NoticeDecision.Denied && decision.reason == DenialReason.NO_CONSENT, "withdrawn consent must deny")
        check(repository.all.isEmpty(), "nothing may be queued")
    }

    private suspend fun revokedRecipient() {
        enqueueAllowed()
        authority.revoke("r1")
        transport.reply(SendOutcome.Sent("m2"))
        val summary = runner.runBatch()
        check(summary.abortedUnauthorized == 1 && summary.sent == 1, "only the still-approved recipient may be sent to")
        check(transport.sent.single().second.chatId.value == 222L, "the revoked chat must receive nothing")
    }

    private suspend fun stopped() {
        enqueueAllowed()
        check(coordinator.cancelInvalidated(AuthorityChange.MonitoringStopped) is Outcome.Success, "cancel failed")
        val summary = runner.runBatch()
        check(summary.sent == 0 && transport.sent.isEmpty(), "nothing may be sent after stop")
        check(states().all { it == DeliveryState.CANCELLED }, "queued deliveries should be CANCELLED")
    }
}
