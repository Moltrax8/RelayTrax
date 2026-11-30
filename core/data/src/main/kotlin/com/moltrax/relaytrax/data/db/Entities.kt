package com.moltrax.relaytrax.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sms_rules",
    indices = [
        Index(value = ["sender_key_hash", "sim_scope"], unique = true),
    ],
)
data class SmsRuleEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "sender_key_hash") val senderKeyHash: ByteArray,
    @ColumnInfo(name = "sender_key_ciphertext") val senderKeyCiphertext: ByteArray,
    @ColumnInfo(name = "sender_kind") val senderKind: String,
    val region: String?,
    val label: String,
    val enabled: Boolean,
    @ColumnInfo(name = "sim_scope") val simScope: String,
    @ColumnInfo(name = "enabled_at") val enabledAt: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "consent")
data class ConsentEntity(
    @PrimaryKey val feature: String,
    val enabled: Boolean,
    val generation: Long,
    @ColumnInfo(name = "policy_version") val policyVersion: Int,
    @ColumnInfo(name = "granted_at") val grantedAt: Long?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "recipient_approvals",
    indices = [
        Index(value = ["chat_id_hash"], unique = true),
    ],
)
data class RecipientApprovalEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "chat_id_hash") val chatIdHash: ByteArray,
    @ColumnInfo(name = "identity_ciphertext") val identityCiphertext: ByteArray,
    val state: String,
    val generation: Long,
    @ColumnInfo(name = "approved_at") val approvedAt: Long,
    @ColumnInfo(name = "revoked_at") val revokedAt: Long?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "events",
    indices = [
        Index(value = ["feature", "occurred_at"]),
        Index(value = ["created_at"]),
    ],
)
data class EventEntity(
    @PrimaryKey val id: String,
    val feature: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "payload_ciphertext") val payloadCiphertext: ByteArray,
    @ColumnInfo(name = "policy_version") val policyVersion: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(
    tableName = "deliveries",
    foreignKeys = [
        ForeignKey(
            entity = EventEntity::class,
            parentColumns = ["id"],
            childColumns = ["event_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = RecipientApprovalEntity::class,
            parentColumns = ["id"],
            childColumns = ["approval_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["event_id", "approval_id"], unique = true),
        Index(value = ["state", "due_at"]),
        Index(value = ["lease_until"]),
        Index(value = ["approval_id"]),
    ],
)
data class DeliveryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "event_id") val eventId: String,
    @ColumnInfo(name = "approval_id") val approvalId: String,
    @ColumnInfo(name = "approval_generation") val approvalGeneration: Long,
    @ColumnInfo(name = "consent_generation") val consentGeneration: Long,
    @ColumnInfo(name = "token_generation") val tokenGeneration: Long,
    @ColumnInfo(name = "policy_version") val policyVersion: Int,
    val state: String,
    val attempt: Int,
    @ColumnInfo(name = "manual_retry_count") val manualRetryCount: Int,
    @ColumnInfo(name = "due_at") val dueAt: Long,
    @ColumnInfo(name = "expires_at") val expiresAt: Long,
    @ColumnInfo(name = "lease_id") val leaseId: String?,
    @ColumnInfo(name = "lease_until") val leaseUntil: Long?,
    val ambiguity: String?,
    @ColumnInfo(name = "safe_error") val safeError: String?,
    @ColumnInfo(name = "remote_message_id") val remoteMessageId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "audit_events",
    indices = [Index(value = ["occurred_at"])],
)
data class AuditEventEntity(
    @PrimaryKey val id: String,
    val action: String,
    val result: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "safe_detail") val safeDetail: String?,
)

@Entity(
    tableName = "update_history",
    indices = [Index(value = ["occurred_at"])],
)
data class UpdateHistoryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "candidate_version_code") val candidateVersionCode: Int,
    @ColumnInfo(name = "candidate_version_name") val candidateVersionName: String,
    val outcome: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "safe_failure") val safeFailure: String?,
)
