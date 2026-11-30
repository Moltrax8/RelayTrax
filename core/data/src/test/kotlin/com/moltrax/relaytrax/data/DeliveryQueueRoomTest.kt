package com.moltrax.relaytrax.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.moltrax.relaytrax.data.repository.RoomAuditLog
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.ports.AuditEntry
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DeliveryQueueRoomTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val persistence = TestPersistence(context)

    @After
    fun tearDown() {
        persistence.close()
    }

    private suspend fun approval(): RecipientApproval =
        (persistence.recipients.upsertApproval(
            RecipientApprovalDraft(null, PrivateChatId(987654321012L), "Owner", null),
        ) as Outcome.Success).value

    private suspend fun consentGeneration(): Long =
        (persistence.consent.setLocalConsent(Feature.SMS_NOTICE, true, 1) as Outcome.Success).value.generation

    private suspend fun enqueue(event: String, token: Long): DeliveryId {
        val approval = approval()
        val result = persistence.deliveries.enqueueAll(
            persistence.smsNotice(eventId = event),
            listOf(
                DeliveryAuthority(approval.id, approval.generation, consentGeneration(), TokenGeneration(token), 1),
            ),
            persistence.clock.now(),
        ) as Outcome.Success
        return (result.value as FanoutResult.Enqueued).perRecipient.getValue(approval.id)
    }

    private suspend fun state(id: DeliveryId) =
        (persistence.deliveries.get(id) as Outcome.Success).value.state

    @Test
    fun aStoredEventReadsBackExactlyAndAnUnknownOneIsNotFound() = runBlocking {
        val notice = persistence.smsNotice(eventId = "event-read", ruleLabel = "Parcels")
        persistence.events.insertIfAbsent(notice)

        assertEquals(notice, (persistence.events.get(EventId("event-read")) as Outcome.Success).value)
        val missing = persistence.events.get(EventId("nope"))
        assertEquals(FailureKind.NOT_FOUND, (missing as Outcome.Failure).failure.kind)
    }

    @Test
    fun aTamperedEventPayloadIsAFailureNotAFabricatedNotice() = runBlocking {
        persistence.events.insertIfAbsent(persistence.smsNotice(eventId = "event-bad"))
        val stored = persistence.database.eventDao().findById("event-bad")!!
        val broken = stored.payloadCiphertext.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        persistence.database.openHelper.writableDatabase.execSQL(
            "UPDATE events SET payload_ciphertext = ? WHERE id = ?",
            arrayOf<Any>(broken, "event-bad"),
        )
        assertTrue(persistence.events.get(EventId("event-bad")) is Outcome.Failure)
    }

    @Test
    fun expireDueExpiresOnlyWaitingRowsPastTheirExpiry() = runBlocking {
        val waiting = enqueue("e-wait", 1)
        assertEquals(0, (persistence.deliveries.expireDue(persistence.clock.now()) as Outcome.Success).value)
        assertEquals(DeliveryState.PENDING, state(waiting))

        persistence.clock.instant = persistence.clock.instant.plus(Duration.ofDays(8))
        assertEquals(1, (persistence.deliveries.expireDue(persistence.clock.now()) as Outcome.Success).value)
        assertEquals(DeliveryState.EXPIRED, state(waiting))
    }

    @Test
    fun aSendingRowIsNeverExpiredByTheBulkQuery() = runBlocking {
        val id = enqueue("e-send", 1)
        persistence.deliveries.claimDue(persistence.clock.now(), "lease-1", Duration.ofMinutes(2), 20)
        persistence.clock.instant = persistence.clock.instant.plus(Duration.ofDays(8))
        persistence.deliveries.expireDue(persistence.clock.now())
        assertEquals(DeliveryState.SENDING, state(id))
    }

    @Test
    fun staleTokenReconciliationCancelsOldRowsAndMakesASendingOneAmbiguous() = runBlocking {
        val old = enqueue("e-old", 1)
        val current = enqueue("e-current", 2)
        val sending = enqueue("e-sending", 1)
        persistence.deliveries.claimDue(persistence.clock.now(), "lease-1", Duration.ofMinutes(2), 1)
        val claimed = listOf(old, sending).first { state(it) == DeliveryState.SENDING }

        val changed = (persistence.deliveries.cancelStaleToken(TokenGeneration(2), persistence.clock.now()) as Outcome.Success).value
        assertEquals(2, changed)
        assertEquals(DeliveryState.PENDING, state(current))
        assertEquals(DeliveryState.AMBIGUOUS, state(claimed))
        val other = listOf(old, sending).first { it != claimed }
        assertEquals(DeliveryState.CANCELLED, state(other))
    }

    @Test
    fun noTokenAtAllCancelsEveryOutstandingRow() = runBlocking {
        val id = enqueue("e-any", 1)
        persistence.deliveries.cancelStaleToken(TokenGeneration(0), persistence.clock.now())
        assertEquals(DeliveryState.CANCELLED, state(id))
    }

    @Test
    fun nextDueAtIsTheEarliestWaitingRowOrNull() = runBlocking {
        assertNull(persistence.deliveries.nextDueAt())
        val id = enqueue("e-due", 1)
        assertEquals(persistence.clock.now(), persistence.deliveries.nextDueAt())

        persistence.deliveries.claimDue(persistence.clock.now(), "lease-1", Duration.ofMinutes(2), 20)
        persistence.deliveries.complete(
            id, "lease-1",
            com.moltrax.relaytrax.domain.SendOutcome.Retryable(
                com.moltrax.relaytrax.domain.Failure(FailureKind.TRANSIENT_NETWORK, "later"),
                Duration.ofSeconds(90),
            ),
        )
        assertEquals(persistence.clock.now().plusSeconds(90), persistence.deliveries.nextDueAt())
    }

    @Test
    fun auditEntriesAreStoredAsSafeRows() = runBlocking {
        val log = RoomAuditLog(persistence.database, persistence.ids)
        val entry = AuditEntry("delivery.cancel", "AMBIGUOUS", "rows=1", persistence.clock.now())
        assertTrue(log.record(entry) is Outcome.Success)

        val rows = persistence.database.auditEventDao().nextBatch(10)
        assertEquals(1, rows.size)
        assertEquals("delivery.cancel", rows.single().action)
        assertEquals("rows=1", rows.single().safeDetail)
        assertEquals(persistence.clock.now().toEpochMilli(), rows.single().occurredAt)
    }

    @Test
    fun anAuditEntryRefusesOversizedOrEmptyFields() {
        val now = persistence.clock.now()
        for (bad in listOf<() -> AuditEntry>(
            { AuditEntry("", "OK", null, now) },
            { AuditEntry("a", "", null, now) },
            { AuditEntry("a", "OK", "x".repeat(257), now) },
            { AuditEntry("a".repeat(65), "OK", null, now) },
        )) {
            val refused = runCatching { bad() }.exceptionOrNull()
            assertTrue(refused is IllegalArgumentException)
        }
    }
}
