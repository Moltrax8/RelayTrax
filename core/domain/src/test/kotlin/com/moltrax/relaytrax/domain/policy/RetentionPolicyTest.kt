package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.RetentionCandidate
import com.moltrax.relaytrax.domain.RetentionDecision
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.Settings
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RetentionPolicyTest {

    private val now = Instant.parse("2026-06-01T00:00:00Z")

    private fun delivery(
        state: DeliveryState,
        updatedAt: Instant = now,
        expiresAt: Instant? = now.plus(Duration.ofDays(3)),
        leaseUntil: Instant? = null,
        id: String = "d1",
    ) = RetentionCandidate(id, RetentionKind.DELIVERY, updatedAt, updatedAt, state, leaseUntil, expiresAt)

    private fun other(kind: RetentionKind, at: Instant, id: String = "x1") =
        RetentionCandidate(id, kind, at, at, null, null, null)

    private fun decide(row: RetentionCandidate, days: Int = 30) = RetentionPolicy.evaluate(row, now, days)

    private val finished = listOf(DeliveryState.SENT, DeliveryState.FAILED, DeliveryState.CANCELLED, DeliveryState.EXPIRED)

    @Test
    fun finishedDeliveriesAreDeletedExactlyWhenTheRetentionPeriodHasPassedForEveryAllowedValue() {
        for (days in listOf(7, 30, 90, 180)) {
            val boundary = now.minus(Duration.ofDays(days.toLong()))
            for (state in finished) {
                assertEquals(RetentionDecision.Delete, decide(delivery(state, boundary), days))
                assertEquals(RetentionDecision.Keep, decide(delivery(state, boundary.plusMillis(1)), days))
            }
        }
    }

    @Test
    fun theRetentionPeriodFollowsTheSettingAndNotAHardCodedValue() {
        val ninetyOne = now.minus(Duration.ofDays(91))
        assertEquals(RetentionDecision.Delete, decide(delivery(DeliveryState.SENT, ninetyOne), 90))
        assertEquals(RetentionDecision.Keep, decide(delivery(DeliveryState.SENT, ninetyOne), 180))
        val settings = Settings.default(DeviceId("d")).copy(retentionDays = 90)
        assertEquals(RetentionDecision.Delete, RetentionPolicy.evaluate(delivery(DeliveryState.SENT, ninetyOne), now, settings))
    }

    @Test
    fun waitingDeliveriesExpireAtTheirExpiryAndNotBefore() {
        for (state in listOf(DeliveryState.PENDING, DeliveryState.RETRYING)) {
            assertEquals(RetentionDecision.Expire, decide(delivery(state, expiresAt = now)))
            assertEquals(RetentionDecision.Expire, decide(delivery(state, expiresAt = now.minusSeconds(1))))
            assertEquals(RetentionDecision.Keep, decide(delivery(state, expiresAt = now.plusMillis(1))))
        }
    }

    @Test
    fun aSendingRowIsNeverExpiredOrDeletedHoweverOld() {
        val ancient = now.minus(Duration.ofDays(1_000))
        assertEquals(RetentionDecision.Keep, decide(delivery(DeliveryState.SENDING, ancient, expiresAt = ancient)))
    }

    @Test
    fun anAmbiguousRowIsKeptUntilItIsResolvedHoweverOld() {
        val ancient = now.minus(Duration.ofDays(1_000))
        assertEquals(RetentionDecision.Keep, decide(delivery(DeliveryState.AMBIGUOUS, ancient, expiresAt = ancient)))
    }

    @Test
    fun anActiveLeaseProtectsARowFromDeletionAndExpiry() {
        val old = now.minus(Duration.ofDays(400))
        val active = now.plusSeconds(30)
        assertEquals(RetentionDecision.Keep, decide(delivery(DeliveryState.SENT, old, leaseUntil = active)))
        assertEquals(RetentionDecision.Keep, decide(delivery(DeliveryState.PENDING, expiresAt = now.minusSeconds(5), leaseUntil = active)))
        assertEquals(RetentionDecision.Delete, decide(delivery(DeliveryState.SENT, old, leaseUntil = now.minusSeconds(1))))
    }

    @Test
    fun eventsAgeFromCreationAndAuditAndUpdateRowsAreKeptThirtyDays() {
        val retention = 90
        assertEquals(RetentionDecision.Delete, decide(other(RetentionKind.EVENT, now.minus(Duration.ofDays(90))), retention))
        assertEquals(RetentionDecision.Keep, decide(other(RetentionKind.EVENT, now.minus(Duration.ofDays(89))), retention))
        for (kind in listOf(RetentionKind.AUDIT, RetentionKind.UPDATE)) {
            assertEquals(RetentionDecision.Delete, decide(other(kind, now.minus(Duration.ofDays(30))), retention))
            assertEquals(RetentionDecision.Keep, decide(other(kind, now.minus(Duration.ofDays(29))), retention))
        }
    }

    @Test
    fun thereIsExactlyOneDecisionPerRecordEvenIfARowIsHandedOverTwice() {
        val old = now.minus(Duration.ofDays(400))
        val settings = Settings.default(DeviceId("d"))
        val rows = listOf(
            delivery(DeliveryState.SENT, old, id = "a"),
            delivery(DeliveryState.SENT, old, id = "a"),
            delivery(DeliveryState.FAILED, old, id = "b"),
            other(RetentionKind.EVENT, old, id = "a"),
        )
        val decisions = RetentionPolicy.evaluateAll(rows, now, settings)
        assertEquals(3, decisions.size)
        assertEquals(setOf("a" to RetentionKind.DELIVERY, "b" to RetentionKind.DELIVERY, "a" to RetentionKind.EVENT),
            decisions.map { it.candidate.recordId to it.candidate.kind }.toSet())
    }
}
