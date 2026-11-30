package com.moltrax.relaytrax.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.HistoryFilter
import com.moltrax.relaytrax.domain.HistoryItem
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.RetentionDecision
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.policy.RetentionPolicy
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class HistoryRetentionRoomTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val persistence = TestPersistence(context)
    private val none = HistoryFilter(null, null, null, null, null)

    @After
    fun tearDown() {
        persistence.close()
    }

    private lateinit var approval: RecipientApproval
    private var consentGeneration = 0L

    private suspend fun setup() {
        consentGeneration = (persistence.consent.setLocalConsent(Feature.SMS_NOTICE, true, 1) as Outcome.Success).value.generation
        approval = (persistence.recipients.upsertApproval(
            RecipientApprovalDraft(null, PrivateChatId(987654321012L), "Owner", null),
        ) as Outcome.Success).value
    }

    private suspend fun enqueue(event: String, occurredAt: Instant = persistence.clock.now()): DeliveryId {
        val result = persistence.deliveries.enqueueAll(
            persistence.smsNotice(eventId = event, occurredAt = occurredAt),
            listOf(DeliveryAuthority(approval.id, approval.generation, consentGeneration, TokenGeneration(1), 1)),
            persistence.clock.now(),
        ) as Outcome.Success
        return (result.value as FanoutResult.Enqueued).perRecipient.getValue(approval.id)
    }

    /** Puts one row in a finished state without touching any other row. */
    private suspend fun finish(id: DeliveryId, outcome: SendOutcome) {
        val current = (persistence.deliveries.get(id) as Outcome.Success).value
        val now = persistence.clock.now()
        val next = when (outcome) {
            is SendOutcome.Sent -> current.copy(
                state = DeliveryState.SENT, attempt = 1, remoteMessageId = outcome.remoteMessageId, updatedAt = now,
            )
            is SendOutcome.Permanent -> current.copy(
                state = DeliveryState.FAILED, attempt = 1, safeError = outcome.failure.safeMessage, updatedAt = now,
            )
            is SendOutcome.Ambiguous -> current.copy(
                state = DeliveryState.AMBIGUOUS, attempt = 1, ambiguity = outcome.reason,
                safeError = outcome.failure.safeMessage, updatedAt = now,
            )
            is SendOutcome.Retryable -> error("not used here")
        }
        check(persistence.deliveries.save(next, current.updatedAt) is Outcome.Success)
    }

    private val sent = SendOutcome.Sent("1")
    private val failed = SendOutcome.Permanent(Failure(FailureKind.PERMANENT_DESTINATION, "blocked"))
    private val ambiguous = SendOutcome.Ambiguous(AmbiguityReason.UNKNOWN_ACK, Failure(FailureKind.AMBIGUOUS, "unsure"))

    private suspend fun allPages(filter: HistoryFilter, limit: Int): List<HistoryItem> {
        val items = mutableListOf<HistoryItem>()
        var cursor: com.moltrax.relaytrax.domain.Cursor? = null
        do {
            val page = persistence.history.page(filter, cursor, limit)
            items += page.items
            cursor = page.nextCursor
        } while (cursor != null)
        return items
    }

    // P07-01
    @Test
    fun pagesAreStableOrderedNewestFirstAndNeverRepeatOrSkipARow() = runBlocking {
        setup()
        val base = persistence.clock.now()
        val ids = (1..7).map { enqueue("e$it", base.plusSeconds(it.toLong())) }
        // Two rows with the exact same time must still be ordered and paged without duplicates.
        val tieA = enqueue("tie-a", base.plusSeconds(100))
        val tieB = enqueue("tie-b", base.plusSeconds(100))

        val paged = allPages(none, 3)
        assertEquals(9, paged.size)
        assertEquals(paged.map { it.id }.toSet().size, paged.size)
        assertEquals(paged.sortedByDescending { it.occurredAt }.map { it.occurredAt }, paged.map { it.occurredAt })
        assertEquals(setOf(tieA, tieB), paged.take(2).map { it.id }.toSet())
        assertEquals((ids + tieA + tieB).toSet(), paged.map { it.id }.toSet())
        assertEquals(paged, allPages(none, 100))
    }

    @Test
    fun theCursorIsOpaqueAndNeverARawIdentifier() = runBlocking {
        setup()
        val id = enqueue("event-cursor")
        enqueue("event-cursor-2")
        val first = persistence.history.page(none, null, 1)
        val cursor = first.nextCursor!!.value
        val lastOnPage = first.items.last()
        assertFalse(cursor.contains(lastOnPage.id.value))
        assertFalse(cursor.contains(id.value))
        assertFalse(cursor.contains(lastOnPage.occurredAt.toEpochMilli().toString()))
        assertTrue(cursor.length <= 256)

        val second = persistence.history.page(none, first.nextCursor, 1)
        assertEquals(1, second.items.size)
        assertTrue(second.items.single().id != lastOnPage.id)
        assertTrue(persistence.history.page(none, com.moltrax.relaytrax.domain.Cursor("garbage"), 5).items.isEmpty())
    }

    @Test
    fun filtersNarrowByFeatureStateAndDateAndAnEmptyResultHasNoCursor() = runBlocking {
        setup()
        val base = persistence.clock.now()
        val a = enqueue("e1", base.plusSeconds(10))
        enqueue("e2", base.plusSeconds(20))
        enqueue("e3", base.plusSeconds(30))
        finish(a, sent)

        assertEquals(1, allPages(none.copy(state = DeliveryState.SENT), 10).size)
        assertEquals(2, allPages(none.copy(state = DeliveryState.PENDING), 10).size)
        assertEquals(3, allPages(none.copy(feature = Feature.SMS_NOTICE), 10).size)
        assertEquals(0, allPages(none.copy(feature = Feature.CALL_SUMMARY), 10).size)
        assertEquals(2, allPages(none.copy(from = base.plusSeconds(20), to = base.plusSeconds(30)), 10).size)

        val empty = persistence.history.page(none.copy(feature = Feature.CALL_SUMMARY), null, 10)
        assertTrue(empty.items.isEmpty())
        assertNull(empty.nextCursor)
    }

    @Test
    fun theSafeMetadataSearchFindsAnErrorTextAndNeverTheEncryptedPayload() = runBlocking {
        setup()
        val id = enqueue("e1")
        finish(id, failed)
        assertEquals(1, allPages(none.copy(query = "blocked"), 10).size)
        assertEquals(0, allPages(none.copy(query = "Family"), 10).size)
        assertEquals(0, allPages(none.copy(query = "987654321012"), 10).size)
    }

    // P07-02
    @Test
    fun statsCountEveryStateAndAmbiguousIsNeverFoldedIntoSentOrPending() = runBlocking {
        setup()
        val a = enqueue("e1")
        val b = enqueue("e2")
        val c = enqueue("e3")
        enqueue("e4")
        for ((id, outcome) in listOf(a to sent, b to failed, c to ambiguous)) {
            finish(id, outcome)
        }

        val stats = persistence.history.observeStats().first()
        assertEquals(4, stats.total)
        assertEquals(1, stats.sent)
        assertEquals(1, stats.failed)
        assertEquals(1, stats.ambiguous)
        assertEquals(1, stats.pending)
        assertEquals(0, stats.sending)
        assertEquals(stats.total, stats.sent + stats.pending + stats.sending + stats.retrying + stats.ambiguous + stats.failed + stats.cancelled + stats.expired)
    }

    // P07-03
    @Test
    fun clearingHistoryDeletesOnlyFinishedRowsAndKeepsPendingSendingAndAmbiguous() = runBlocking {
        setup()
        val a = enqueue("e1")
        val b = enqueue("e2")
        val c = enqueue("e3")
        enqueue("e4")
        enqueue("e5")
        finish(a, sent)
        finish(b, failed)
        finish(c, ambiguous)
        // Exactly one of the two waiting rows is claimed and so stays SENDING; the other stays PENDING.
        val d = persistence.deliveries.claimDue(persistence.clock.now(), "lease-x", Duration.ofMinutes(2), 1).single().id

        val cleared = persistence.history.clearTerminal(persistence.clock.now().plus(Duration.ofDays(1)))
        assertEquals(2, (cleared as Outcome.Success).value)

        val remaining = persistence.history.observeStats().first()
        assertEquals(3, remaining.total)
        assertEquals(1, remaining.ambiguous)
        assertEquals(1, remaining.sending)
        assertEquals(1, remaining.pending)
        assertEquals(DeliveryState.SENDING, (persistence.deliveries.get(d) as Outcome.Success).value.state)
    }

    // P07-04
    @Test
    fun retentionOffersOnlyRowsItCanActOnSoKeptRowsCannotStarveTheOthers() = runBlocking {
        setup()
        val ambiguousIds = (1..5).map { enqueue("amb-$it") }
        val old = enqueue("old-sent")
        ambiguousIds.forEach { finish(it, ambiguous) }
        finish(old, sent)
        val waiting = enqueue("still-waiting")

        // Sixty days on, the waiting row is past its seven-day expiry and so is actionable too;
        // the five ambiguous rows are not offered at all.
        persistence.clock.instant = persistence.clock.instant.plus(Duration.ofDays(60))
        val batch = persistence.retention.nextBatch(RetentionKind.DELIVERY, persistence.clock.now(), 2)
        assertEquals(setOf(old.value, waiting.value), batch.map { it.recordId }.toSet())
        assertTrue(batch.none { it.state == DeliveryState.AMBIGUOUS })
    }

    @Test
    fun retentionDeletesAgedFinishedRowsThenTheirOrphanedEventsButNotAmbiguousOnes() = runBlocking {
        setup()
        val sentId = enqueue("ev-sent")
        val ambiguousId = enqueue("ev-ambiguous")
        finish(sentId, sent)
        finish(ambiguousId, ambiguous)

        persistence.clock.instant = persistence.clock.instant.plus(Duration.ofDays(31))
        val now = persistence.clock.now()
        val settings = Settings.default(DeviceId("d"))

        val deliveries = RetentionPolicy.evaluateAll(persistence.retention.nextBatch(RetentionKind.DELIVERY, now, 100), now, settings)
        assertEquals(listOf(RetentionDecision.Delete), deliveries.map { it.decision })
        assertEquals(1, (persistence.retention.apply(deliveries) as Outcome.Success).value.deliveriesDeleted)

        val events = RetentionPolicy.evaluateAll(persistence.retention.nextBatch(RetentionKind.EVENT, now, 100), now, settings)
        assertEquals(1, (persistence.retention.apply(events) as Outcome.Success).value.eventsDeleted)

        assertEquals(DeliveryState.AMBIGUOUS, (persistence.deliveries.get(ambiguousId) as Outcome.Success).value.state)
        assertTrue(persistence.events.get(com.moltrax.relaytrax.domain.EventId("ev-ambiguous")) is Outcome.Success)
        assertTrue(persistence.events.get(com.moltrax.relaytrax.domain.EventId("ev-sent")) is Outcome.Failure)
    }

    @Test
    fun anActiveLeaseIsNeverPurgedEvenIfAskedTo() = runBlocking {
        setup()
        val id = enqueue("ev-leased")
        val claimed = persistence.deliveries.claimDue(persistence.clock.now(), "lease-x", Duration.ofMinutes(2), 1).single()
        val candidate = com.moltrax.relaytrax.domain.RetentionCandidate(
            claimed.id.value, RetentionKind.DELIVERY, claimed.createdAt, claimed.updatedAt, DeliveryState.SENT, null, claimed.expiresAt,
        )
        val forced = persistence.retention.apply(
            listOf(com.moltrax.relaytrax.domain.RetentionDecisionEntry(candidate, RetentionDecision.Delete)),
        ) as Outcome.Success
        assertEquals(0, forced.value.deliveriesDeleted)
        assertEquals(DeliveryState.SENDING, (persistence.deliveries.get(id) as Outcome.Success).value.state)
    }

    @Test
    fun auditAndUpdateRowsAgeOutAfterThirtyDays() = runBlocking {
        val log = com.moltrax.relaytrax.data.repository.RoomAuditLog(persistence.database, persistence.ids)
        log.record(com.moltrax.relaytrax.domain.ports.AuditEntry("a", "OK", null, persistence.clock.now()))
        persistence.clock.instant = persistence.clock.instant.plus(Duration.ofDays(31))
        val now = persistence.clock.now()
        val batch = persistence.retention.nextBatch(RetentionKind.AUDIT, now, 10)
        val decisions = RetentionPolicy.evaluateAll(batch, now, Settings.default(DeviceId("d")))
        assertEquals(1, (persistence.retention.apply(decisions) as Outcome.Success).value.auditsDeleted)
    }
}
