package com.moltrax.relaytrax.delivery

import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RetentionCandidate
import com.moltrax.relaytrax.domain.RetentionDecision
import com.moltrax.relaytrax.domain.RetentionDecisionEntry
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.RetentionReport
import com.moltrax.relaytrax.domain.ports.RetentionStore
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hands out candidates oldest first and, like the Room store, only rows retention can act on.
 * `apply` removes what it is told to delete and moves expired waiting rows to `EXPIRED`.
 */
private class FakeRetentionStore(private val clock: FixedClock) : RetentionStore {
    val rows = mutableListOf<RetentionCandidate>()
    var failApply = false
    var batches = 0
        private set

    override suspend fun nextBatch(kind: RetentionKind, now: Instant, limit: Int): List<RetentionCandidate> {
        batches++
        return rows.filter { it.kind == kind }
            .filter { row ->
                when (row.kind) {
                    RetentionKind.DELIVERY -> row.state in finished ||
                        (row.state in waiting && row.expiresAt != null && !now.isBefore(row.expiresAt))
                    RetentionKind.EVENT -> deliveryEventIds.none { it == row.recordId }
                    else -> true
                }
            }
            .sortedBy { it.updatedAt }
            .take(limit)
    }

    val deliveryEventIds get() = rows.filter { it.kind == RetentionKind.DELIVERY }.map { eventOf[it.recordId] }

    val eventOf = mutableMapOf<String, String>()

    override suspend fun apply(decisions: List<RetentionDecisionEntry>): Outcome<RetentionReport> {
        if (failApply) return Outcome.Failure(Failure(FailureKind.STORAGE, "no"))
        var events = 0; var deliveries = 0; var audits = 0; var updates = 0; var expired = 0
        for (entry in decisions) {
            val row = entry.candidate
            when (entry.decision) {
                RetentionDecision.Keep -> Unit
                RetentionDecision.Delete -> if (rows.remove(row)) when (row.kind) {
                    RetentionKind.EVENT -> events++
                    RetentionKind.DELIVERY -> deliveries++
                    RetentionKind.AUDIT -> audits++
                    RetentionKind.UPDATE -> updates++
                }
                RetentionDecision.Expire -> {
                    val index = rows.indexOf(row)
                    if (index >= 0) {
                        rows[index] = row.copy(state = DeliveryState.EXPIRED, updatedAt = clock.now())
                        expired++
                    }
                }
            }
        }
        return Outcome.Success(RetentionReport(events, deliveries, audits, updates, expired))
    }

    private companion object {
        val finished = setOf(DeliveryState.SENT, DeliveryState.FAILED, DeliveryState.CANCELLED, DeliveryState.EXPIRED)
        val waiting = setOf(DeliveryState.PENDING, DeliveryState.RETRYING)
    }
}

class RetentionWorkerTest {

    private val clock = FixedClock(Instant.parse("2026-06-01T00:00:00Z"))
    private val store = FakeRetentionStore(clock)
    private val worker = RetentionWorker(store, InMemorySettingsStore(), clock)
    private val old = clock.now().minus(Duration.ofDays(400))
    private var next = 0

    private fun delivery(state: DeliveryState, updated: Instant = old, event: String = "e${next++}", expires: Instant? = null): RetentionCandidate {
        val id = "d${next++}"
        store.eventOf[id] = event
        return RetentionCandidate(id, RetentionKind.DELIVERY, updated, updated, state, null, expires)
    }

    private fun event(id: String, at: Instant = old) = RetentionCandidate(id, RetentionKind.EVENT, at, at, null, null, null)

    private fun report(): RetentionReport = (kotlinx.coroutines.runBlocking { worker.runOnce() } as Outcome.Success).value

    @Test
    fun agedFinishedRowsAreDeletedAndYoungOnesAreKept() {
        store.rows += delivery(DeliveryState.SENT)
        store.rows += delivery(DeliveryState.FAILED)
        val young = delivery(DeliveryState.SENT, updated = clock.now().minus(Duration.ofDays(5)))
        store.rows += young

        val result = report()
        assertEquals(2, result.deliveriesDeleted)
        assertEquals(listOf(young), store.rows.toList())
    }

    @Test
    fun ambiguousAndSendingRowsAreNeverTouchedAndDoNotStarveTheOnesBehindThem() {
        repeat(Limits.RETENTION_BATCH + 50) { store.rows += delivery(DeliveryState.AMBIGUOUS) }
        store.rows += delivery(DeliveryState.SENDING)
        store.rows += delivery(DeliveryState.SENT, updated = old.plusSeconds(10))

        val result = report()
        assertEquals(1, result.deliveriesDeleted)
        assertEquals(Limits.RETENTION_BATCH + 51, store.rows.size)
        assertTrue(store.rows.none { it.state == DeliveryState.SENT })
    }

    @Test
    fun waitingRowsPastExpiryAreExpiredAndThenAgeOutOnLaterRuns() {
        store.rows += delivery(DeliveryState.PENDING, expires = clock.now().minusSeconds(1))
        store.rows += delivery(DeliveryState.RETRYING, expires = clock.now().plusSeconds(100))

        val result = report()
        assertEquals(1, result.expired)
        assertEquals(setOf(DeliveryState.EXPIRED, DeliveryState.RETRYING), store.rows.mapNotNull { it.state }.toSet())
    }

    @Test
    fun manyDeletableRowsAreClearedInBoundedBatches() {
        repeat(250) { store.rows += delivery(DeliveryState.SENT) }
        val result = report()
        assertEquals(250, result.deliveriesDeleted)
        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun anEventLosesItsLastDeliveryAndIsCleanedUpInTheSameRun() {
        store.rows += delivery(DeliveryState.SENT, event = "shared")
        store.rows += event("shared")
        store.rows += event("lonely")
        val kept = delivery(DeliveryState.AMBIGUOUS, event = "held")
        store.rows += kept
        store.rows += event("held")

        val result = report()
        assertEquals(1, result.deliveriesDeleted)
        assertEquals(2, result.eventsDeleted)
        assertEquals(setOf("held"), store.rows.filter { it.kind == RetentionKind.EVENT }.map { it.recordId }.toSet())
    }

    @Test
    fun auditAndUpdateRowsAreTrimmedAtThirtyDays() {
        store.rows += RetentionCandidate("a1", RetentionKind.AUDIT, old, old, null, null, null)
        store.rows += RetentionCandidate("u1", RetentionKind.UPDATE, old, old, null, null, null)
        val fresh = clock.now().minus(Duration.ofDays(2))
        store.rows += RetentionCandidate("a2", RetentionKind.AUDIT, fresh, fresh, null, null, null)

        val result = report()
        assertEquals(1, result.auditsDeleted)
        assertEquals(1, result.updatesDeleted)
        assertEquals(1, store.rows.size)
    }

    @Test
    fun anEmptyStoreStopsAfterOneQueryPerKindAndAStoreFailureIsReported() = runTest {
        assertEquals(RetentionReport(0, 0, 0, 0, 0), (worker.runOnce() as Outcome.Success).value)
        assertEquals(4, store.batches)

        store.rows += delivery(DeliveryState.SENT)
        store.failApply = true
        assertTrue(worker.runOnce() is Outcome.Failure)
    }
}
