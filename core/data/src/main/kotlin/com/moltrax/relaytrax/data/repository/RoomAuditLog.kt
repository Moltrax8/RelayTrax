package com.moltrax.relaytrax.data.repository

import com.moltrax.relaytrax.data.db.AuditEventEntity
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ports.AuditEntry
import com.moltrax.relaytrax.domain.ports.AuditLog
import com.moltrax.relaytrax.domain.ports.IdFactory
import kotlinx.coroutines.CancellationException

/** Writes safe audit rows. The caller supplies only bounded, non-sensitive text. */
class RoomAuditLog(
    private val database: RelayDatabase,
    private val ids: IdFactory,
) : AuditLog {

    override suspend fun record(entry: AuditEntry): Outcome<Unit> = try {
        database.auditEventDao().insert(
            AuditEventEntity(
                id = ids.next(),
                action = entry.action,
                result = entry.result,
                occurredAt = entry.at.toEpochMilli(),
                safeDetail = entry.detail,
            ),
        )
        Outcome.Success(Unit)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        Outcome.Failure(Failure(FailureKind.STORAGE, "Audit entry could not be stored"))
    }
}
