package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.delivery.testing.FixedJitter
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.AuthoritySnapshot
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.DenialReason
import com.moltrax.relaytrax.domain.EventId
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
import com.moltrax.relaytrax.domain.TokenGeneration
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val T0: Instant = Instant.parse("2026-01-01T00:00:00Z")

internal fun record(
    id: String = "d1",
    state: DeliveryState = DeliveryState.PENDING,
    attempt: Int = 0,
    manual: Int = 0,
    due: Instant = T0,
    expires: Instant = T0.plus(Duration.ofDays(7)),
    lease: String? = null,
    leaseUntil: Instant? = null,
    ambiguity: AmbiguityReason? = null,
    updated: Instant = T0,
) = DeliveryRecord(
    id = DeliveryId(id),
    eventId = EventId("e1"),
    feature = Feature.SMS_NOTICE,
    approvalId = RecipientId("r1"),
    approvalGeneration = 1,
    consentGeneration = 1,
    tokenGeneration = TokenGeneration(1),
    policyVersion = PolicyVersions.SMS_NOTICE,
    state = state,
    attempt = attempt,
    manualRetryCount = manual,
    nextDueAt = due,
    expiresAt = expires,
    leaseId = lease,
    leaseUntil = leaseUntil,
    ambiguity = ambiguity,
    safeError = null,
    remoteMessageId = null,
    createdAt = T0,
    updatedAt = updated,
)

class DeliveryStateMachineTest {

    private val now = T0.plusSeconds(100)
    private val fail = Failure(FailureKind.TRANSIENT_NETWORK, "later")

    private fun sending(lease: String = "L1") =
        record(state = DeliveryState.SENDING, lease = lease, leaseUntil = now.plusSeconds(120))

    private fun ok(outcome: Outcome<DeliveryRecord>) = (outcome as Outcome.Success).value
    private fun refused(outcome: Outcome<DeliveryRecord>) = (outcome as Outcome.Failure).failure.kind

    @Test
    fun claimingNeedsADueUnexpiredWaitingRow() {
        val claim = DeliveryEvent.Claim("L1", Duration.ofMinutes(2))
        val claimed = ok(DeliveryStateMachine.transition(record(), claim, now))
        assertEquals(DeliveryState.SENDING, claimed.state)
        assertEquals("L1", claimed.leaseId)
        assertEquals(now.plusSeconds(120), claimed.leaseUntil)

        assertTrue(DeliveryStateMachine.transition(record(due = now.plusSeconds(1)), claim, now) is Outcome.Failure)
        assertTrue(DeliveryStateMachine.transition(record(expires = now), claim, now) is Outcome.Failure)
        assertTrue(DeliveryStateMachine.transition(record(state = DeliveryState.RETRYING), claim, now) is Outcome.Success)
        for (state in listOf(DeliveryState.SENT, DeliveryState.FAILED, DeliveryState.CANCELLED, DeliveryState.EXPIRED)) {
            assertTrue(DeliveryStateMachine.transition(record(state = state), claim, now) is Outcome.Failure)
        }
    }

    @Test
    fun completionsNeedTheActiveLeaseAndAStaleLeaseIsRejected() {
        val events = listOf(
            DeliveryEvent.Sent("OLD", "1"),
            DeliveryEvent.RetryLater("OLD", fail, now),
            DeliveryEvent.FailPermanently("OLD", fail),
            DeliveryEvent.MarkAmbiguous("OLD", AmbiguityReason.UNKNOWN_ACK, fail),
            DeliveryEvent.AbortBeforeDispatch("OLD"),
        )
        for (event in events) {
            assertEquals(FailureKind.CONFLICT, refused(DeliveryStateMachine.transition(sending("L1"), event, now)))
            assertEquals(FailureKind.CONFLICT, refused(DeliveryStateMachine.transition(record(), event, now)))
        }
    }

    @Test
    fun eachCompletionLeavesTheExpectedStateAndClearsTheLease() {
        val sent = ok(DeliveryStateMachine.transition(sending(), DeliveryEvent.Sent("L1", "42"), now))
        assertEquals(DeliveryState.SENT, sent.state)
        assertEquals(1, sent.attempt)
        assertEquals("42", sent.remoteMessageId)
        assertNull(sent.leaseId)

        val retry = ok(DeliveryStateMachine.transition(sending(), DeliveryEvent.RetryLater("L1", fail, now.plusSeconds(30)), now))
        assertEquals(DeliveryState.RETRYING, retry.state)
        assertEquals(now.plusSeconds(30), retry.nextDueAt)

        val failed = ok(DeliveryStateMachine.transition(sending(), DeliveryEvent.FailPermanently("L1", fail), now))
        assertEquals(DeliveryState.FAILED, failed.state)

        val ambiguous = ok(
            DeliveryStateMachine.transition(sending(), DeliveryEvent.MarkAmbiguous("L1", AmbiguityReason.NETWORK_TIMEOUT, fail), now),
        )
        assertEquals(DeliveryState.AMBIGUOUS, ambiguous.state)
        assertEquals(AmbiguityReason.NETWORK_TIMEOUT, ambiguous.ambiguity)
    }

    @Test
    fun aRetryNeverIsDuePastExpiry() {
        val expires = now.plusSeconds(50)
        val row = record(state = DeliveryState.SENDING, lease = "L1", leaseUntil = now.plusSeconds(120), expires = expires)
        val retry = ok(DeliveryStateMachine.transition(row, DeliveryEvent.RetryLater("L1", fail, now.plusSeconds(500)), now))
        assertEquals(expires, retry.nextDueAt)
    }

    @Test
    fun cancelIsCancelledWhenWaitingAndAmbiguousWhenAnInFlightRequestMayExist() {
        assertEquals(DeliveryState.CANCELLED, ok(DeliveryStateMachine.transition(record(), DeliveryEvent.Cancel, now)).state)
        assertEquals(
            DeliveryState.CANCELLED,
            ok(DeliveryStateMachine.transition(record(state = DeliveryState.RETRYING), DeliveryEvent.Cancel, now)).state,
        )
        val inFlight = ok(DeliveryStateMachine.transition(sending(), DeliveryEvent.Cancel, now))
        assertEquals(DeliveryState.AMBIGUOUS, inFlight.state)
        assertEquals(AmbiguityReason.UNKNOWN_ACK, inFlight.ambiguity)
        assertNull(inFlight.leaseId)

        for (state in listOf(DeliveryState.SENT, DeliveryState.FAILED, DeliveryState.EXPIRED, DeliveryState.CANCELLED)) {
            assertTrue(DeliveryStateMachine.transition(record(state = state), DeliveryEvent.Cancel, now) is Outcome.Failure)
        }
    }

    @Test
    fun abortBeforeDispatchCancelsOnlyAClaimedRowWithItsLease() {
        val aborted = ok(DeliveryStateMachine.transition(sending(), DeliveryEvent.AbortBeforeDispatch("L1"), now))
        assertEquals(DeliveryState.CANCELLED, aborted.state)
        assertNull(aborted.leaseId)
    }

    @Test
    fun onlyAWaitingRowPastItsExpiryExpiresAndASendingRowNeverDoes() {
        val past = T0.plusSeconds(10)
        assertEquals(DeliveryState.EXPIRED, ok(DeliveryStateMachine.transition(record(expires = past), DeliveryEvent.Expire, now)).state)
        assertTrue(DeliveryStateMachine.transition(record(), DeliveryEvent.Expire, now) is Outcome.Failure)
        val sendingPast = record(state = DeliveryState.SENDING, lease = "L1", leaseUntil = now.plusSeconds(5), expires = past)
        assertTrue(DeliveryStateMachine.transition(sendingPast, DeliveryEvent.Expire, now) is Outcome.Failure)
    }

    @Test
    fun anExpiredLeaseBecomesAmbiguousAndNeverARetry() {
        val stale = record(state = DeliveryState.SENDING, lease = "L1", leaseUntil = now.minusSeconds(1))
        val recovered = ok(DeliveryStateMachine.transition(stale, DeliveryEvent.LeaseExpired, now))
        assertEquals(DeliveryState.AMBIGUOUS, recovered.state)
        assertEquals(AmbiguityReason.LEASE_EXPIRED, recovered.ambiguity)
        assertTrue(DeliveryStateMachine.transition(sending(), DeliveryEvent.LeaseExpired, now) is Outcome.Failure)
    }

    @Test
    fun manualRetryRestartsAFailedRowAndKeepsTheOriginalExpiry() {
        val failed = record(state = DeliveryState.FAILED, attempt = 8, manual = 1)
        val retried = ok(DeliveryStateMachine.transition(failed, DeliveryEvent.ManualRetry(false), now))
        assertEquals(DeliveryState.PENDING, retried.state)
        assertEquals(0, retried.attempt)
        assertEquals(2, retried.manualRetryCount)
        assertEquals(failed.expiresAt, retried.expiresAt)
        assertEquals(now, retried.nextDueAt)
        assertNull(retried.safeError)
    }

    @Test
    fun anAmbiguousRetryNeedsTheDuplicateRiskAcknowledgement() {
        val ambiguous = record(state = DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.UNKNOWN_ACK)
        assertEquals(FailureKind.CONFLICT, refused(DeliveryStateMachine.transition(ambiguous, DeliveryEvent.ManualRetry(false), now)))
        val retried = ok(DeliveryStateMachine.transition(ambiguous, DeliveryEvent.ManualRetry(true), now))
        assertEquals(DeliveryState.PENDING, retried.state)
        assertNull(retried.ambiguity)
    }

    @Test
    fun manualRetryHasABudgetOfThreeAndStopsAtExpiry() {
        assertTrue(DeliveryStateMachine.transition(record(state = DeliveryState.FAILED, manual = 2), DeliveryEvent.ManualRetry(false), now) is Outcome.Success)
        assertTrue(DeliveryStateMachine.transition(record(state = DeliveryState.FAILED, manual = 3), DeliveryEvent.ManualRetry(false), now) is Outcome.Failure)
        val expired = record(state = DeliveryState.FAILED, expires = now)
        assertEquals(FailureKind.EXPIRED, refused(DeliveryStateMachine.transition(expired, DeliveryEvent.ManualRetry(false), now)))
    }

    @Test
    fun resolvingClosesAnAmbiguousRowWithoutSendingAndClearsTheAmbiguity() {
        val ambiguous = record(state = DeliveryState.AMBIGUOUS, ambiguity = AmbiguityReason.NETWORK_TIMEOUT)
        val failed = ok(DeliveryStateMachine.transition(ambiguous, DeliveryEvent.Resolve(AmbiguousResolution.MARK_FAILED), now))
        val cancelled = ok(DeliveryStateMachine.transition(ambiguous, DeliveryEvent.Resolve(AmbiguousResolution.MARK_CANCELLED), now))
        assertEquals(DeliveryState.FAILED, failed.state)
        assertEquals(DeliveryState.CANCELLED, cancelled.state)
        assertNull(failed.ambiguity)
        assertTrue(DeliveryStateMachine.transition(record(), DeliveryEvent.Resolve(AmbiguousResolution.MARK_FAILED), now) is Outcome.Failure)
    }

    @Test
    fun sentCancelledAndExpiredNeverBecomePendingAgain() {
        val everything = listOf(
            DeliveryEvent.ManualRetry(true), DeliveryEvent.Cancel, DeliveryEvent.Expire, DeliveryEvent.LeaseExpired,
            DeliveryEvent.Resolve(AmbiguousResolution.MARK_FAILED), DeliveryEvent.Claim("L", Duration.ofMinutes(1)),
        )
        for (state in listOf(DeliveryState.SENT, DeliveryState.CANCELLED, DeliveryState.EXPIRED)) {
            for (event in everything) {
                assertTrue("$state $event", DeliveryStateMachine.transition(record(state = state), event, now) is Outcome.Failure)
            }
        }
    }
}

class RetryPolicyTest {

    private val now = T0
    private fun policy(fraction: Double = 0.5) = RetryPolicy(FixedJitter(fraction))
    private fun at(decision: RetryDecision) = decision as RetryDecision.RetryAt

    @Test
    fun delayDoublesFromThirtySecondsWithNoJitterAtTheMidpoint() {
        val expected = listOf(30L, 60L, 120L, 240L)
        expected.forEachIndexed { attempt, seconds ->
            assertEquals(Duration.ofSeconds(seconds), at(policy().next(record(attempt = attempt), now, null)).delay)
        }
    }

    @Test
    fun jitterStaysWithinPlusOrMinusTwentyPercent() {
        val low = at(policy(0.0).next(record(), now, null)).delay.toMillis()
        val high = at(policy(0.999_999).next(record(), now, null)).delay.toMillis()
        assertEquals(24_000L, low)
        assertTrue(high in 35_990L..36_000L)
    }

    @Test
    fun theDelayIsCappedAtOneHour() {
        val capped = at(policy().next(record(attempt = 6), now, null))
        assertEquals(Duration.ofSeconds(1_920), capped.delay)
        val big = at(policy(0.999_999).next(record(attempt = 6, expires = T0.plus(Duration.ofDays(7))), now, Duration.ofDays(2)))
        assertEquals(Duration.ofSeconds(3_600), big.delay)
    }

    @Test
    fun aLongerServerWaitIsHonoredAndAShorterOneIsNot() {
        assertEquals(Duration.ofSeconds(600), at(policy().next(record(), now, Duration.ofSeconds(600))).delay)
        assertEquals(Duration.ofSeconds(30), at(policy().next(record(), now, Duration.ofSeconds(5))).delay)
    }

    @Test
    fun theAttemptBudgetAndExpiryEndRetrying() {
        assertEquals(RetryDecision.GiveUp(GiveUpReason.ATTEMPT_BUDGET), policy().next(record(attempt = 7), now, null))
        assertTrue(policy().next(record(attempt = 6), now, null) is RetryDecision.RetryAt)

        val soon = record(expires = now.plusSeconds(30))
        assertEquals(RetryDecision.GiveUp(GiveUpReason.EXPIRY), policy().next(soon, now, null))
    }
}

class DeliveryAuthorizationTest {

    private val approval = RecipientApproval(
        RecipientId("r1"), PrivateChatId(5), "Ann", null, ApprovalState.APPROVED, 1, T0, null,
    )

    private fun capability(ready: Boolean = true) = CapabilitySnapshot(
        mapOf(PermissionKind.RECEIVE_SMS to if (ready) CapabilityStatus.READY else CapabilityStatus.DENIED),
        true,
        T0,
    )

    private fun snapshot(
        consent: ConsentSnapshot = ConsentSnapshot(Feature.SMS_NOTICE, true, 1, T0, PolicyVersions.SMS_NOTICE),
        approval: RecipientApproval = this.approval,
        token: Long = 1,
        state: MonitoringState = MonitoringState.ACTIVE,
        capability: CapabilitySnapshot = capability(),
        policy: Int = PolicyVersions.SMS_NOTICE,
        feature: Feature = Feature.SMS_NOTICE,
    ) = AuthoritySnapshot(feature, consent, approval, TokenGeneration(token), state, T0, capability, policy)

    private fun reason(snapshot: AuthoritySnapshot) =
        (DeliveryAuthorization.check(record(), snapshot) as AuthorizationDecision.Denied).reason

    @Test
    fun anExactMatchIsAllowed() {
        assertEquals(AuthorizationDecision.Allowed, DeliveryAuthorization.check(record(), snapshot()))
    }

    @Test
    fun everyMismatchIsADenialWithItsReason() {
        assertEquals(DenialReason.NO_CONSENT, reason(snapshot(consent = ConsentSnapshot(Feature.SMS_NOTICE, true, 2, T0, 1))))
        assertEquals(DenialReason.NO_CONSENT, reason(snapshot(consent = ConsentSnapshot(Feature.SMS_NOTICE, false, 2, null, 0))))
        assertEquals(DenialReason.POLICY_OUTDATED, reason(snapshot(policy = PolicyVersions.SMS_NOTICE + 1)))
        assertEquals(DenialReason.NO_RECIPIENT, reason(snapshot(approval = approval.copy(state = ApprovalState.REVOKED, generation = 2, revokedAt = T0))))
        assertEquals(DenialReason.NO_RECIPIENT, reason(snapshot(approval = approval.copy(generation = 2))))
        assertEquals(DenialReason.NO_RECIPIENT, reason(snapshot(approval = approval.copy(id = RecipientId("other")))))
        assertEquals(DenialReason.NO_TOKEN, reason(snapshot(token = 2)))
        assertEquals(DenialReason.NO_TOKEN, reason(snapshot(token = 0)))
        assertEquals(DenialReason.NO_CAPABILITY, reason(snapshot(capability = capability(false))))
        assertEquals(DenialReason.UNKNOWN, reason(snapshot(feature = Feature.CALL_SUMMARY)))
    }

    @Test
    fun monitoringStatesDenyExceptActiveAndADegradedFeatureThatIsStillCapable() {
        assertEquals(AuthorizationDecision.Allowed, DeliveryAuthorization.check(record(), snapshot(state = MonitoringState.DEGRADED)))
        assertEquals(DenialReason.INACTIVE, reason(snapshot(state = MonitoringState.INACTIVE)))
        assertEquals(DenialReason.INACTIVE, reason(snapshot(state = MonitoringState.STOPPING)))
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, reason(snapshot(state = MonitoringState.STARTING)))
        assertEquals(DenialReason.MONITORING_UNAVAILABLE, reason(snapshot(state = MonitoringState.BLOCKED)))
        assertEquals(DenialReason.NO_CAPABILITY, reason(snapshot(state = MonitoringState.DEGRADED, capability = capability(false))))
    }
}
