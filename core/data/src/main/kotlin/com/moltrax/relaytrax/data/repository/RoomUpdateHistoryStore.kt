package com.moltrax.relaytrax.data.repository

import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.data.db.UpdateHistoryEntity
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.UpdateHistoryItem
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import kotlinx.coroutines.CancellationException

class RoomUpdateHistoryStore(
    private val database: RelayDatabase,
    private val ids: IdFactory,
) : UpdateHistoryStore {

    override suspend fun record(item: UpdateHistoryItem): Outcome<Unit> = try {
        database.updateHistoryDao().insert(
            UpdateHistoryEntity(
                id = ids.next(),
                candidateVersionCode = item.versionCode,
                candidateVersionName = item.versionName,
                outcome = item.outcome.name,
                occurredAt = item.occurredAt.toEpochMilli(),
                safeFailure = item.safeFailure,
            ),
        )
        Outcome.Success(Unit)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Update history could not be stored")
    }

    override suspend fun recent(limit: Int): List<UpdateHistoryItem> =
        database.updateHistoryDao()
            .recent(limit.coerceIn(1, Limits.UPDATE_HISTORY_RECENT))
            .mapNotNull { entity -> runCatching { entity.toDomain() }.getOrNull() }
}
