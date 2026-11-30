package com.moltrax.relaytrax.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ConsentDao {
    @Query("SELECT * FROM consent WHERE feature = :feature")
    suspend fun find(feature: String): ConsentEntity?

    @Upsert
    suspend fun upsert(entity: ConsentEntity)
}

@Dao
interface RecipientApprovalDao {
    @Query("SELECT * FROM recipient_approvals ORDER BY approved_at ASC")
    suspend fun list(): List<RecipientApprovalEntity>

    @Query("SELECT * FROM recipient_approvals WHERE id = :id")
    suspend fun findById(id: String): RecipientApprovalEntity?

    @Query("SELECT * FROM recipient_approvals WHERE chat_id_hash = :hash LIMIT 1")
    suspend fun findByHash(hash: ByteArray): RecipientApprovalEntity?

    @Query("SELECT COUNT(*) FROM recipient_approvals WHERE state = 'APPROVED'")
    suspend fun countApproved(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: RecipientApprovalEntity)

    @Update
    suspend fun update(entity: RecipientApprovalEntity): Int
}

@Dao
interface SmsRuleDao {
    @Query("SELECT * FROM sms_rules ORDER BY label ASC")
    suspend fun list(): List<SmsRuleEntity>

    @Query("SELECT * FROM sms_rules WHERE id = :id")
    suspend fun findById(id: String): SmsRuleEntity?

    @Query("SELECT * FROM sms_rules WHERE sender_key_hash = :hash AND sim_scope = :simScope LIMIT 1")
    suspend fun findByHashAndScope(hash: ByteArray, simScope: String): SmsRuleEntity?

    @Query("SELECT COUNT(*) FROM sms_rules")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: SmsRuleEntity)

    @Update
    suspend fun update(entity: SmsRuleEntity): Int

    @Query("DELETE FROM sms_rules WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query(
        "UPDATE sms_rules SET enabled = :enabled, enabled_at = :enabledAt, updated_at = :updatedAt " +
            "WHERE id = :id",
    )
    suspend fun setEnabled(
        id: String,
        enabled: Boolean,
        enabledAt: Long?,
        updatedAt: Long,
    ): Int
}

@Dao
interface EventDao {
    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun findById(id: String): EventEntity?

    @Query("SELECT feature FROM events WHERE id = :id")
    suspend fun featureOf(id: String): String?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: EventEntity)

    @Query("SELECT * FROM events WHERE id NOT IN (SELECT DISTINCT event_id FROM deliveries) " +
        "ORDER BY created_at ASC LIMIT :limit")
    suspend fun nextUnreferenced(limit: Int): List<EventEntity>

    @Query("DELETE FROM events WHERE id = :id AND NOT EXISTS " +
        "(SELECT 1 FROM deliveries WHERE event_id = :id)")
    suspend fun deleteIfUnreferenced(id: String): Int
}

@Dao
interface DeliveryDao {
    @Query("SELECT * FROM deliveries WHERE id = :id")
    suspend fun findById(id: String): DeliveryEntity?

    @Query("SELECT * FROM deliveries WHERE event_id = :eventId AND approval_id = :approvalId")
    suspend fun findByEventAndApproval(eventId: String, approvalId: String): DeliveryEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: DeliveryEntity)

    @Update
    suspend fun update(entity: DeliveryEntity): Int

    @Query(
        "SELECT COUNT(*) FROM deliveries WHERE state IN ('PENDING','SENDING','RETRYING','AMBIGUOUS')",
    )
    suspend fun countOutstanding(): Int

    @Query(
        "SELECT * FROM deliveries WHERE state IN ('PENDING','RETRYING') " +
            "AND due_at <= :now AND expires_at > :now ORDER BY due_at ASC LIMIT :limit",
    )
    suspend fun due(now: Long, limit: Int): List<DeliveryEntity>

    @Query(
        "UPDATE deliveries SET state = 'SENDING', lease_id = :leaseId, lease_until = :leaseUntil, " +
            "updated_at = :now WHERE id = :id AND state IN ('PENDING','RETRYING')",
    )
    suspend fun markSending(id: String, leaseId: String, leaseUntil: Long, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'LEASE_EXPIRED', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now " +
            "WHERE state = 'SENDING' AND lease_until IS NOT NULL AND lease_until < :now",
    )
    suspend fun recoverStale(now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'CANCELLED', ambiguity = NULL, lease_id = NULL, " +
            "lease_until = NULL, updated_at = :now " +
            "WHERE state IN ('PENDING','RETRYING') " +
            "AND event_id IN (SELECT id FROM events WHERE feature = :feature)",
    )
    suspend fun cancelPendingForFeature(feature: String, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'UNKNOWN_ACK', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now " +
            "WHERE state = 'SENDING' " +
            "AND event_id IN (SELECT id FROM events WHERE feature = :feature)",
    )
    suspend fun ambiguousSendingForFeature(feature: String, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'CANCELLED', ambiguity = NULL, lease_id = NULL, " +
            "lease_until = NULL, updated_at = :now " +
            "WHERE state IN ('PENDING','RETRYING') AND approval_id = :approvalId",
    )
    suspend fun cancelPendingForApproval(approvalId: String, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'UNKNOWN_ACK', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now " +
            "WHERE state = 'SENDING' AND approval_id = :approvalId",
    )
    suspend fun ambiguousSendingForApproval(approvalId: String, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'CANCELLED', ambiguity = NULL, lease_id = NULL, " +
            "lease_until = NULL, updated_at = :now " +
            "WHERE state IN ('PENDING','RETRYING') AND token_generation = :tokenGeneration",
    )
    suspend fun cancelPendingForToken(tokenGeneration: Long, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'UNKNOWN_ACK', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now " +
            "WHERE state = 'SENDING' AND token_generation = :tokenGeneration",
    )
    suspend fun ambiguousSendingForToken(tokenGeneration: Long, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'CANCELLED', ambiguity = NULL, lease_id = NULL, " +
            "lease_until = NULL, updated_at = :now " +
            "WHERE state IN ('PENDING','RETRYING') AND policy_version != :policyVersion",
    )
    suspend fun cancelPendingForPolicy(policyVersion: Int, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'UNKNOWN_ACK', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now " +
            "WHERE state = 'SENDING' AND policy_version != :policyVersion",
    )
    suspend fun ambiguousSendingForPolicy(policyVersion: Int, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'CANCELLED', ambiguity = NULL, lease_id = NULL, " +
            "lease_until = NULL, updated_at = :now " +
            "WHERE state IN ('PENDING','RETRYING') AND token_generation != :tokenGeneration",
    )
    suspend fun cancelPendingNotToken(tokenGeneration: Long, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'UNKNOWN_ACK', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now " +
            "WHERE state = 'SENDING' AND token_generation != :tokenGeneration",
    )
    suspend fun ambiguousSendingNotToken(tokenGeneration: Long, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'EXPIRED', updated_at = :now " +
            "WHERE state IN ('PENDING','RETRYING') AND expires_at <= :now",
    )
    suspend fun expireDue(now: Long): Int

    @Query("SELECT MIN(due_at) FROM deliveries WHERE state IN ('PENDING','RETRYING')")
    suspend fun nextDueAt(): Long?

    @Query(
        "UPDATE deliveries SET state = 'CANCELLED', ambiguity = NULL, lease_id = NULL, " +
            "lease_until = NULL, updated_at = :now WHERE state IN ('PENDING','RETRYING')",
    )
    suspend fun cancelAllPending(now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'AMBIGUOUS', ambiguity = 'UNKNOWN_ACK', " +
            "lease_id = NULL, lease_until = NULL, updated_at = :now WHERE state = 'SENDING'",
    )
    suspend fun ambiguousAllSending(now: Long): Int

    @Query(
        "SELECT d.id AS id, d.event_id AS eventId, e.feature AS feature, " +
            "e.occurred_at AS occurredAt, d.state AS state, d.ambiguity AS ambiguity, " +
            "d.safe_error AS safeError, d.remote_message_id AS remoteMessageId, " +
            "d.approval_id AS approvalId, r.identity_ciphertext AS identityCiphertext, " +
            "e.payload_ciphertext AS payloadCiphertext, " +
            "d.manual_retry_count AS manualRetryCount, d.expires_at AS expiresAt " +
            "FROM deliveries d " +
            "JOIN events e ON e.id = d.event_id " +
            "JOIN recipient_approvals r ON r.id = d.approval_id " +
            "WHERE (:feature IS NULL OR e.feature = :feature) " +
            "AND (:state IS NULL OR d.state = :state) " +
            "AND (:from IS NULL OR e.occurred_at >= :from) " +
            "AND (:to IS NULL OR e.occurred_at <= :to) " +
            "AND (:query IS NULL OR d.remote_message_id LIKE :query ESCAPE '\\' " +
            "OR d.safe_error LIKE :query ESCAPE '\\' OR d.id LIKE :query ESCAPE '\\') " +
            "AND (e.occurred_at < :cursorTime OR (e.occurred_at = :cursorTime AND d.id < :cursorId)) " +
            "ORDER BY e.occurred_at DESC, d.id DESC LIMIT :limit",
    )
    suspend fun historyPage(
        feature: String?,
        state: String?,
        from: Long?,
        to: Long?,
        query: String?,
        cursorTime: Long,
        cursorId: String,
        limit: Int,
    ): List<HistoryRow>

    @Query("SELECT state, COUNT(*) AS count FROM deliveries GROUP BY state")
    fun observeStateCounts(): Flow<List<StateCountRow>>

    @Query(
        "DELETE FROM deliveries WHERE state IN ('SENT','FAILED','CANCELLED','EXPIRED') " +
            "AND updated_at < :before",
    )
    suspend fun clearTerminal(before: Long): Int

    // Only rows retention can act on: finished rows, and waiting rows past their expiry. Rows that
    // must be kept (sending, ambiguous, still waiting) would otherwise fill every batch and starve
    // the finished rows behind them.
    @Query(
        "SELECT * FROM deliveries WHERE state IN ('SENT','FAILED','CANCELLED','EXPIRED') " +
            "OR (state IN ('PENDING','RETRYING') AND expires_at <= :now) " +
            "ORDER BY updated_at ASC LIMIT :limit",
    )
    suspend fun nextRetentionBatch(now: Long, limit: Int): List<DeliveryEntity>

    @Query(
        "DELETE FROM deliveries WHERE id = :id AND (lease_until IS NULL OR lease_until <= :now)",
    )
    suspend fun deleteIfNotLeased(id: String, now: Long): Int

    @Query(
        "UPDATE deliveries SET state = 'EXPIRED', updated_at = :now " +
            "WHERE id = :id AND state IN ('PENDING','RETRYING') " +
            "AND (lease_until IS NULL OR lease_until <= :now)",
    )
    suspend fun expire(id: String, now: Long): Int
}

data class HistoryRow(
    val id: String,
    val eventId: String,
    val feature: String,
    val occurredAt: Long,
    val state: String,
    val ambiguity: String?,
    val safeError: String?,
    val remoteMessageId: String?,
    val approvalId: String,
    val identityCiphertext: ByteArray,
    val payloadCiphertext: ByteArray,
    val manualRetryCount: Int,
    val expiresAt: Long,
)

data class StateCountRow(
    val state: String,
    val count: Long,
)

@Dao
interface AuditEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AuditEventEntity)

    @Query("SELECT * FROM audit_events ORDER BY occurred_at ASC LIMIT :limit")
    suspend fun nextBatch(limit: Int): List<AuditEventEntity>

    @Query("DELETE FROM audit_events WHERE id = :id")
    suspend fun delete(id: String): Int
}

@Dao
interface UpdateHistoryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: UpdateHistoryEntity)

    @Query("SELECT * FROM update_history ORDER BY occurred_at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<UpdateHistoryEntity>

    @Query("SELECT * FROM update_history ORDER BY occurred_at ASC LIMIT :limit")
    suspend fun nextBatch(limit: Int): List<UpdateHistoryEntity>

    @Query("DELETE FROM update_history WHERE id = :id")
    suspend fun delete(id: String): Int
}
