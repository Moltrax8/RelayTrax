package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.delivery.testing.FakeAuthorityProvider
import com.moltrax.relaytrax.delivery.testing.FakeTokenAuthority
import com.moltrax.relaytrax.delivery.testing.FixedJitter
import com.moltrax.relaytrax.delivery.testing.InMemoryDeliveryRepository
import com.moltrax.relaytrax.delivery.testing.InMemoryEventRepository
import com.moltrax.relaytrax.delivery.testing.RecordingAuditLog
import com.moltrax.relaytrax.delivery.testing.RecordingScheduler
import com.moltrax.relaytrax.delivery.testing.ScriptedTransport
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import com.moltrax.relaytrax.domain.testing.TestAuthorityChangeBus
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeliveryFlowTest {

    private val clock = FixedClock(Instant.parse("2026-01-01T00:00:00Z"))
    private val events = InMemoryEventRepository()
    private val repository = InMemoryDeliveryRepository(events, clock)
    private val authority = FakeAuthorityProvider { clock.now() }
    private val tokens = FakeTokenAuthority(1)
    private val audit = RecordingAuditLog()
    private val scheduler = RecordingScheduler()
    private val transport = ScriptedTransport()
    private val coordinator = DeliveryCoordinator(repository, authority, tokens, audit, scheduler, clock)
    private val runner = DeliveryRunner(
        repository, events, authority, transport, RetryPolicy(FixedJitter(0.5)), clock, SequenceIdFactory("lease"),
    )

    init {
        authority.approve("r1", chat = 111)
        authority.approve("r2", chat = 222)
    }

    private fun notice(id: String = "event-1", label: String = "Bank") = SafeNotice(
        EventId(id), DeviceId("device"), "Test phone", Feature.SMS_NOTICE, clock.now(),
        SmsFields(label, null, false), PolicyVersions.SMS_NOTICE,
    )

    private suspend fun enqueue(n: SafeNotice = notice()): FanoutResult =
        (coordinator.enqueue(n) as Outcome.Success).value

    private fun ids(result: FanoutResult) = (result as FanoutResult.Enqueued).perRecipient
    private fun row(id: DeliveryId) = repository.all.first { it.id == id }
    private fun states() = repository.all.associate { it.approvalId.value to it.state }
    private fun sent(vararg remote: String) = remote.map { SendOutcome.Sent(it) }

    // P06-01 / P06-07
    @Test
    fun enqueueIsAllOrNothingWithAPerRecipientResultAndWakesTheWorker() = runTest {
        val result = ids(enqueue())
        assertEquals(setOf(RecipientId("r1"), RecipientId("r2")), result.keys)
        assertEquals(2, repository.all.size)
        assertTrue(repository.all.all { it.state == DeliveryState.PENDING && it.attempt == 0 })
        assertEquals(listOf(clock.now()), scheduler.times)
    }

    @Test
    fun anIdenticalEventAndRecipientIsIdempotent() = runTest {
        val first = ids(enqueue())
        val second = ids(enqueue())
        assertEquals(first, second)
        assertEquals(2, repository.all.size)
    }

    @Test
    fun aDifferentPayloadForTheSameEventIdRejectsTheWholeFanout() = runTest {
        enqueue(notice(label = "Bank"))
        val conflict = enqueue(notice(label = "Different")) as FanoutResult.Rejected
        assertEquals(FailureKind.CONFLICT, conflict.failure.kind)
        assertEquals(2, repository.all.size)
    }

    @Test
    fun noApprovedRecipientIsRejectedAndInsertsNothing() = runTest {
        authority.approvals.clear()
        val rejected = enqueue() as FanoutResult.Rejected
        assertEquals(FailureKind.NO_RECIPIENT, rejected.failure.kind)
        assertTrue(repository.all.isEmpty())

        authority.approve("r1", 1)
        authority.consent = authority.consent.copy(enabled = false, grantedAt = null, policyVersion = 0)
        assertEquals(FailureKind.NO_RECIPIENT, (enqueue() as FanoutResult.Rejected).failure.kind)
    }

    @Test
    fun aFullQueueRejectsEverythingAndNeverPartiallyEnqueues() = runTest {
        repeat(Limits.MAX_OUTSTANDING_DELIVERIES - 1) { n ->
            repository.put(record(id = "fill-$n", state = DeliveryState.PENDING))
        }
        val rejected = enqueue() as FanoutResult.Rejected
        assertEquals(FailureKind.QUEUE_FULL, rejected.failure.kind)
        assertEquals(Limits.MAX_OUTSTANDING_DELIVERIES - 1, repository.all.size)
        assertEquals(Limits.MAX_OUTSTANDING_DELIVERIES - 1, repository.countOutstanding())
    }

    @Test
    fun aStalePolicyAuthorityIsRejectedBeforeTheRepository() = runTest {
        authority.policyVersion = PolicyVersions.SMS_NOTICE + 1
        val stale = enqueue(notice().copy(policyVersion = PolicyVersions.SMS_NOTICE)) as FanoutResult.Rejected
        assertEquals(FailureKind.VALIDATION, stale.failure.kind)
        assertTrue(repository.all.isEmpty())
    }

    // P06-02
    @Test
    fun simultaneousClaimsNeverGiveARowToTwoWorkers() = runBlocking {
        enqueue()
        repeat(30) { n -> repository.put(record(id = "extra-$n")) }
        val claims = (1..8).map { worker ->
            async(Dispatchers.Default) {
                repository.claimDue(clock.now(), "lease-$worker", Duration.ofMinutes(2), 20)
            }
        }.awaitAll()
        val claimedIds = claims.flatten().map { it.id.value }
        assertEquals(claimedIds.size, claimedIds.toSet().size)
        assertEquals(32, claimedIds.size)
        assertTrue(repository.all.all { it.state == DeliveryState.SENDING })
    }

    @Test
    fun aStaleLeaseCannotCompleteARow() = runTest {
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        repository.claimDue(clock.now(), "L1", Duration.ofMinutes(2), 20)
        val stale = repository.complete(id, "L-OTHER", SendOutcome.Sent("9"))
        assertEquals(FailureKind.CONFLICT, (stale as Outcome.Failure).failure.kind)
        assertEquals(DeliveryState.SENDING, row(id).state)
    }

    // P06-03
    @Test
    fun anExpiredClaimBecomesAmbiguousAndIsNeverResent() = runTest {
        enqueue()
        repository.claimDue(clock.now(), "L1", Duration.ofMinutes(2), 20)
        clock.instant = clock.instant.plusSeconds(121)

        val summary = runner.runBatch()
        assertTrue(repository.all.all { it.state == DeliveryState.AMBIGUOUS })
        assertTrue(repository.all.all { it.ambiguity == AmbiguityReason.LEASE_EXPIRED })
        assertEquals(0, summary.claimed)
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun offlineThenReconnectRetriesAndEventuallySends() = runTest {
        authority.approvals.remove("r2")
        enqueue()
        transport.reply(SendOutcome.Retryable(Failure(FailureKind.TRANSIENT_NETWORK, "offline"), null))
        val first = runner.runBatch()
        assertEquals(1, first.retrying)
        assertEquals(DeliveryState.RETRYING, repository.all.single().state)
        assertEquals(clock.now().plusSeconds(30), first.nextDueAt)

        val tooEarly = runner.runBatch()
        assertEquals(0, tooEarly.claimed)

        clock.instant = first.nextDueAt!!
        transport.reply(SendOutcome.Sent("7"))
        assertEquals(1, runner.runBatch().sent)
        assertEquals(DeliveryState.SENT, repository.all.single().state)
        assertEquals(2, repository.all.single().attempt)
    }

    @Test
    fun aProcessRestartSimplyResumesFromTheStoredRows() = runTest {
        enqueue()
        transport.reply(SendOutcome.Sent("1"))
        transport.reply(SendOutcome.Sent("2"))
        // A brand new runner, as after process death: it only has the repository.
        val restarted = DeliveryRunner(repository, events, authority, transport, RetryPolicy(FixedJitter(0.5)), clock, SequenceIdFactory("again"))
        assertEquals(2, restarted.runBatch().sent)
        assertEquals(0, restarted.runBatch().claimed)
    }

    // P06-04
    @Test
    fun aRevokedRecipientIsCancelledBeforeAnyRequestAndTheOtherStillSends() = runTest {
        enqueue()
        authority.revoke("r1")
        transport.reply(SendOutcome.Sent("5"))
        val summary = runner.runBatch()

        assertEquals(1, summary.sent)
        assertEquals(1, summary.abortedUnauthorized)
        assertEquals(DeliveryState.CANCELLED, states().getValue("r1"))
        assertEquals(DeliveryState.SENT, states().getValue("r2"))
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun authorityIsCheckedAgainImmediatelyBeforeEachRequest() = runTest {
        authority.approvals.remove("r2")
        enqueue()
        transport.reply(SendOutcome.Sent("5"))
        runner.runBatch()
        assertEquals(2, authority.snapshotCalls)
    }

    @Test
    fun aTokenRotationNeverSendsWithTheNewTokenAndCancelsOldRows() = runTest {
        enqueue()
        authority.tokenGeneration = 2
        tokens.generation = 2
        val summary = runner.runBatch()
        assertEquals(2, summary.abortedUnauthorized)
        assertTrue(transport.sent.isEmpty())
        assertTrue(repository.all.all { it.state == DeliveryState.CANCELLED })
    }

    @Test
    fun startupReconciliationCancelsOldTokenRowsAndMakesASendingRowAmbiguous() = runTest {
        enqueue()
        repository.claimDue(clock.now(), "L1", Duration.ofMinutes(2), 1)
        tokens.generation = 2

        val changed = (coordinator.reconcileToken() as Outcome.Success).value
        assertEquals(2, changed)
        assertEquals(setOf(DeliveryState.CANCELLED, DeliveryState.AMBIGUOUS), repository.all.map { it.state }.toSet())
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun noTokenAtAllCancelsEverythingOutstanding() = runTest {
        enqueue()
        tokens.generation = 0
        coordinator.reconcileToken()
        assertTrue(repository.all.none { it.state == DeliveryState.PENDING })
    }

    @Test
    fun eachAuthorityChangeCancelsExactlyWhatItInvalidates() = runTest {
        enqueue()
        val first = row(ids(enqueue()).getValue(RecipientId("r1")))
        assertEquals(1, (coordinator.cancelInvalidated(AuthorityChange.ApprovalRevoked(RecipientId("r1"), 2)) as Outcome.Success).value)
        assertEquals(DeliveryState.CANCELLED, row(first.id).state)
        assertEquals(DeliveryState.PENDING, states().getValue("r2"))

        assertEquals(1, (coordinator.cancelInvalidated(AuthorityChange.ConsentChanged(Feature.SMS_NOTICE, 2)) as Outcome.Success).value)
        assertTrue(repository.all.none { it.state == DeliveryState.PENDING })
    }

    @Test
    fun stopCancelsAllPendingAndPolicyOrTokenChangesCancelByTheirOwnKey() = runTest {
        enqueue()
        assertEquals(0, (coordinator.cancelInvalidated(AuthorityChange.PolicyChanged(PolicyVersions.SMS_NOTICE)) as Outcome.Success).value)
        assertEquals(0, (coordinator.cancelInvalidated(AuthorityChange.TokenReplaced(TokenGeneration(5), TokenGeneration(6))) as Outcome.Success).value)
        assertEquals(2, (coordinator.cancelInvalidated(AuthorityChange.PolicyChanged(PolicyVersions.SMS_NOTICE + 1)) as Outcome.Success).value)
    }

    @Test
    fun monitoringStoppedCancelsAllPending() = runTest {
        enqueue()
        coordinator.cancelInvalidated(AuthorityChange.MonitoringStopped)
        assertTrue(repository.all.all { it.state == DeliveryState.CANCELLED })
    }

    @Test
    fun theCoordinatorFollowsTheBusAndAFailedHandlingDoesNotEndIt() = runTest {
        enqueue()
        val bus = TestAuthorityChangeBus()
        coordinator.observe(bus, kotlinx.coroutines.CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        bus.emit(AuthorityChange.ApprovalRevoked(RecipientId("r2"), 2))
        assertEquals(DeliveryState.CANCELLED, states().getValue("r2"))
        assertEquals(DeliveryState.PENDING, states().getValue("r1"))
    }

    @Test
    fun cancellingWhileTheRequestIsInFlightLeavesTheRowAmbiguousAndTheLateResultIsDiscarded() = runTest {
        authority.approvals.remove("r2")
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        transport.beforeSend = { coordinator.cancel(id) }
        transport.reply(SendOutcome.Sent("late"))

        val summary = runner.runBatch()
        assertEquals(1, summary.leaseLost)
        assertEquals(0, summary.sent)
        assertEquals(DeliveryState.AMBIGUOUS, row(id).state)
        assertTrue(audit.entries.any { it.action == "delivery.cancel" && it.result == "AMBIGUOUS" })
    }

    @Test
    fun cancellingAWaitingRowCancelsItAndAFinishedRowCannotBeCancelled() = runTest {
        authority.approvals.remove("r2")
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        assertTrue(coordinator.cancel(id) is Outcome.Success)
        assertEquals(DeliveryState.CANCELLED, row(id).state)
        assertTrue(coordinator.cancel(id) is Outcome.Failure)
        assertEquals(FailureKind.NOT_FOUND, (coordinator.cancel(DeliveryId("ghost")) as Outcome.Failure).failure.kind)
    }

    // P06-05
    @Test
    fun rateLimitHonorsTheServerWaitAndPermanentFailureEndsTheRow() = runTest {
        authority.approvals.remove("r2")
        enqueue()
        transport.reply(SendOutcome.Retryable(Failure(FailureKind.RATE_LIMIT, "slow down"), Duration.ofSeconds(600)))
        val limited = runner.runBatch()
        assertEquals(clock.now().plusSeconds(600), limited.nextDueAt)

        clock.instant = limited.nextDueAt!!
        transport.reply(SendOutcome.Permanent(Failure(FailureKind.PERMANENT_DESTINATION, "blocked")))
        runner.runBatch()
        assertEquals(DeliveryState.FAILED, repository.all.single().state)
        assertEquals("blocked", repository.all.single().safeError)
    }

    @Test
    fun theAttemptBudgetEndsRetryingInFailure() = runTest {
        authority.approvals.remove("r2")
        repository.put(record(id = "d9", attempt = 7).copy(approvalId = RecipientId("r1")))
        transport.reply(SendOutcome.Retryable(Failure(FailureKind.TRANSIENT_NETWORK, "still down"), null))
        runner.runBatch()
        assertEquals(DeliveryState.FAILED, repository.all.single().state)
    }

    @Test
    fun anAmbiguousSendAndAThrowingTransportAreNeverRetriedAutomatically() = runTest {
        enqueue()
        transport.reply(SendOutcome.Ambiguous(AmbiguityReason.NETWORK_TIMEOUT, Failure(FailureKind.AMBIGUOUS, "timeout")))
        transport.crash(IOException("reset"))
        val summary = runner.runBatch()
        assertEquals(2, summary.ambiguous)
        assertTrue(repository.all.all { it.state == DeliveryState.AMBIGUOUS })

        clock.instant = clock.instant.plusSeconds(3_600)
        assertEquals(0, runner.runBatch().claimed)
        assertEquals(2, transport.sent.size)
    }

    @Test
    fun anExpiredRowIsExpiredAndNeverSent() = runTest {
        enqueue()
        clock.instant = clock.instant.plus(Duration.ofDays(8))
        runner.runBatch()
        assertTrue(repository.all.all { it.state == DeliveryState.EXPIRED })
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun manualRetryAfterAFailureNeedsAuthorizationAndHasABudget() = runTest {
        authority.approvals.remove("r2")
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        transport.reply(SendOutcome.Permanent(Failure(FailureKind.PERMANENT_DESTINATION, "blocked")))
        runner.runBatch()

        val retried = (coordinator.retryManually(id, false) as Outcome.Success).value
        assertEquals(DeliveryState.PENDING, retried.state)
        assertEquals(1, retried.manualRetryCount)
        assertTrue(audit.entries.any { it.action == "delivery.retry" })
        assertEquals(clock.now(), scheduler.times.last())

        authority.tokenGeneration = 2
        val unauthorized = coordinator.retryManually(id, false)
        assertEquals(FailureKind.CONFLICT, (unauthorized as Outcome.Failure).failure.kind)
    }

    @Test
    fun anAmbiguousManualRetryNeedsTheDuplicateRiskAcknowledgement() = runTest {
        authority.approvals.remove("r2")
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        transport.reply(SendOutcome.Ambiguous(AmbiguityReason.UNKNOWN_ACK, Failure(FailureKind.AMBIGUOUS, "unsure")))
        runner.runBatch()

        assertTrue(coordinator.retryManually(id, false) is Outcome.Failure)
        assertEquals(DeliveryState.AMBIGUOUS, row(id).state)
        assertTrue(coordinator.retryManually(id, true) is Outcome.Success)
        assertEquals(DeliveryState.PENDING, row(id).state)
    }

    @Test
    fun resolvingAnAmbiguousRowNeverSendsAndIsAudited() = runTest {
        authority.approvals.remove("r2")
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        transport.reply(SendOutcome.Ambiguous(AmbiguityReason.NETWORK_TIMEOUT, Failure(FailureKind.AMBIGUOUS, "unsure")))
        runner.runBatch()
        val before = transport.sent.size

        assertEquals(DeliveryState.FAILED, (coordinator.resolveAmbiguous(id, AmbiguousResolution.MARK_FAILED) as Outcome.Success).value.state)
        assertEquals(before, transport.sent.size)
        assertTrue(audit.entries.any { it.action == "delivery.resolve" && it.result == "MARK_FAILED" && it.detail == "NETWORK_TIMEOUT" })
        assertTrue(coordinator.resolveAmbiguous(id, AmbiguousResolution.MARK_CANCELLED) is Outcome.Failure)
    }

    // P06-06
    @Test
    fun recipientsHaveIndependentOutcomesAndTheDestinationCarriesTheTokenGeneration() = runTest {
        enqueue()
        transport.reply(SendOutcome.Sent("ok"))
        transport.reply(SendOutcome.Permanent(Failure(FailureKind.PERMANENT_DESTINATION, "blocked")))
        val summary = runner.runBatch()

        assertEquals(1, summary.sent)
        assertEquals(1, summary.failed)
        assertEquals(setOf(DeliveryState.SENT, DeliveryState.FAILED), repository.all.map { it.state }.toSet())
        assertTrue(transport.sent.all { it.second.expectedTokenGeneration == TokenGeneration(1) })
        assertEquals(setOf(111L, 222L), transport.sent.map { it.second.chatId.value }.toSet())
    }

    @Test
    fun anUnreadableEventFailsThatRowOnlyAndAnUnverifiableAuthorityRetriesLater() = runTest {
        authority.approvals.remove("r2")
        val id = ids(enqueue()).getValue(RecipientId("r1"))
        events.remove(EventId("event-1"))
        runner.runBatch()
        assertEquals(DeliveryState.FAILED, row(id).state)

        repository.put(record(id = "d7").copy(approvalId = RecipientId("r1")))
        authority.snapshotFailure = Failure(FailureKind.STORAGE, "disk")
        runner.runBatch()
        assertEquals(DeliveryState.RETRYING, row(DeliveryId("d7")).state)
        assertFalse(transport.sent.any())
    }

    @Test
    fun auditEntriesAndFailuresNeverContainChatIdsOrTokens() = runTest {
        enqueue()
        transport.reply(SendOutcome.Sent("1"))
        transport.reply(SendOutcome.Sent("2"))
        runner.runBatch()
        for (id in repository.all.map { it.id }) coordinator.cancel(id)
        val text = audit.entries.joinToString { "${it.action} ${it.result} ${it.detail}" } +
            repository.all.joinToString { "${it.safeError} ${it.remoteMessageId}" }
        assertFalse(text.contains("111"))
        assertFalse(text.contains("222"))
        assertNull(repository.all.firstOrNull { it.safeError?.contains("token", ignoreCase = true) == true })
    }

    @Test
    fun aFullBatchSchedulesTheWorkerAgainRightAway() = runTest {
        authority.approvals.remove("r2")
        repeat(25) { n -> repository.put(record(id = "bulk-$n").copy(approvalId = RecipientId("r1"))) }
        repeat(20) { transport.reply(SendOutcome.Sent("x")) }
        val summary = runner.runBatch()
        assertEquals(Limits.WORKER_BATCH, summary.claimed)
        assertEquals(clock.now(), summary.nextDueAt)
    }

    @Test
    fun theOutstandingCountMatchesTheStatesThatCountAsOutstanding() = runTest {
        for (state in DeliveryState.entries) {
            val extra = if (state == DeliveryState.SENDING) {
                record(id = "s-$state", state = state, lease = "L", leaseUntil = clock.now().plusSeconds(60))
            } else if (state == DeliveryState.AMBIGUOUS) {
                record(id = "s-$state", state = state, ambiguity = AmbiguityReason.UNKNOWN_ACK)
            } else {
                record(id = "s-$state", state = state)
            }
            repository.put(extra)
        }
        assertEquals(4, repository.countOutstanding())
    }
}
