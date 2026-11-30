package com.moltrax.relaytrax.data.repository

import androidx.room.withTransaction
import com.moltrax.relaytrax.data.db.DeliveryEntity
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RetentionCandidate
import com.moltrax.relaytrax.domain.RetentionDecision
import com.moltrax.relaytrax.domain.RetentionDecisionEntry
import com.moltrax.relaytrax.domain.RetentionKind
import com.moltrax.relaytrax.domain.RetentionReport
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.RetentionStore
import kotlinx.coroutines.CancellationException
import java.time.Instant

class RoomRetentionStore(
    private val database: RelayDatabase,
    private val clock: Clock,
) : RetentionStore {

    override suspend fun nextBatch(
        kind: RetentionKind,
        now: Instant,
        limit: Int,
    ): List<RetentionCandidate> {
        val bounded = limit.coerceIn(1, Limits.RETENTION_BATCH)
        return when (kind) {
            RetentionKind.EVENT -> database.eventDao().nextUnreferenced(bounded).map { entity ->
                RetentionCandidate(
                    recordId = entity.id,
                    kind = RetentionKind.EVENT,
                    createdAt = Instant.ofEpochMilli(entity.createdAt),
                    updatedAt = Instant.ofEpochMilli(entity.createdAt),
                    state = null,
                    leaseUntil = null,
                    expiresAt = null,
                )
            }
            RetentionKind.DELIVERY -> database.deliveryDao().nextRetentionBatch(now.toEpochMilli(), bounded)
                .map(::toCandidate)
            RetentionKind.AUDIT -> database.auditEventDao().nextBatch(bounded).map { entity ->
                RetentionCandidate(
                    recordId = entity.id,
                    kind = RetentionKind.AUDIT,
                    createdAt = Instant.ofEpochMilli(entity.occurredAt),
                    updatedAt = Instant.ofEpochMilli(entity.occurredAt),
                    state = null,
                    leaseUntil = null,
                    expiresAt = null,
                )
            }
            RetentionKind.UPDATE -> database.updateHistoryDao().nextBatch(bounded).map { entity ->
                RetentionCandidate(
                    recordId = entity.id,
                    kind = RetentionKind.UPDATE,
                    createdAt = Instant.ofEpochMilli(entity.occurredAt),
                    updatedAt = Instant.ofEpochMilli(entity.occurredAt),
                    state = null,
                    leaseUntil = null,
                    expiresAt = null,
                )
            }
        }
    }

    override suspend fun apply(
        decisions: List<RetentionDecisionEntry>,
    ): Outcome<RetentionReport> = try {
        val now = clock.now().toEpochMilli()
        database.withTransaction {
            var eventsDeleted = 0
            var deliveriesDeleted = 0
            var auditsDeleted = 0
            var updatesDeleted = 0
            var expired = 0
            for (entry in decisions) {
                when (entry.decision) {
                    RetentionDecision.Keep -> Unit
                    RetentionDecision.Delete -> when (entry.candidate.kind) {
                        RetentionKind.EVENT -> eventsDeleted +=
                            database.eventDao().deleteIfUnreferenced(entry.candidate.recordId)
                        RetentionKind.DELIVERY -> deliveriesDeleted +=
                            database.deliveryDao()
                                .deleteIfNotLeased(entry.candidate.recordId, now)
                        RetentionKind.AUDIT -> auditsDeleted +=
                            database.auditEventDao().delete(entry.candidate.recordId)
                        RetentionKind.UPDATE -> updatesDeleted +=
                            database.updateHistoryDao().delete(entry.candidate.recordId)
                    }
                    RetentionDecision.Expire -> {
                        if (entry.candidate.kind == RetentionKind.DELIVERY) {
                            expired += database.deliveryDao().expire(entry.candidate.recordId, now)
                        }
                    }
                }
            }
            Outcome.Success(
                RetentionReport(
                    eventsDeleted = eventsDeleted,
                    deliveriesDeleted = deliveriesDeleted,
                    auditsDeleted = auditsDeleted,
                    updatesDeleted = updatesDeleted,
                    expired = expired,
                ),
            )
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Retention could not be applied")
    }

    private fun toCandidate(entity: DeliveryEntity): RetentionCandidate = RetentionCandidate(
        recordId = entity.id,
        kind = RetentionKind.DELIVERY,
        createdAt = Instant.ofEpochMilli(entity.createdAt),
        updatedAt = Instant.ofEpochMilli(entity.updatedAt),
        state = DeliveryState.valueOf(entity.state),
        leaseUntil = entity.leaseUntil?.let(Instant::ofEpochMilli),
        expiresAt = Instant.ofEpochMilli(entity.expiresAt),
    )
}
