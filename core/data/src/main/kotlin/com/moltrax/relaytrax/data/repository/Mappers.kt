package com.moltrax.relaytrax.data.repository

import com.moltrax.relaytrax.data.db.ConsentEntity
import com.moltrax.relaytrax.data.db.DeliveryEntity
import com.moltrax.relaytrax.data.db.EventEntity
import com.moltrax.relaytrax.data.db.RecipientApprovalEntity
import com.moltrax.relaytrax.data.db.RecipientIdentityCodec
import com.moltrax.relaytrax.data.db.SenderKeyCodec
import com.moltrax.relaytrax.data.db.SmsRuleEntity
import com.moltrax.relaytrax.data.db.UpdateHistoryEntity
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.UpdateHistoryItem
import com.moltrax.relaytrax.domain.UpdateOutcome
import java.time.Instant

internal fun ConsentEntity.toDomain(): ConsentSnapshot = ConsentSnapshot(
    feature = Feature.valueOf(feature),
    enabled = enabled,
    generation = generation,
    grantedAt = grantedAt?.let(Instant::ofEpochMilli),
    policyVersion = policyVersion,
)

internal fun ConsentSnapshot.toEntity(updatedAt: Instant): ConsentEntity = ConsentEntity(
    feature = feature.name,
    enabled = enabled,
    generation = generation,
    policyVersion = policyVersion,
    grantedAt = grantedAt?.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
)

internal fun RecipientApprovalEntity.toDomain(
    identity: RecipientIdentityCodec.Identity,
): RecipientApproval = RecipientApproval(
    id = RecipientId(id),
    privateChatId = identity.privateChatId,
    displayName = identity.displayName,
    username = identity.username,
    state = ApprovalState.valueOf(state),
    generation = generation,
    approvedAt = Instant.ofEpochMilli(approvedAt),
    revokedAt = revokedAt?.let(Instant::ofEpochMilli),
)

internal fun DeliveryEntity.toDomain(feature: Feature): DeliveryRecord = DeliveryRecord(
    id = DeliveryId(id),
    eventId = EventId(eventId),
    feature = feature,
    approvalId = RecipientId(approvalId),
    approvalGeneration = approvalGeneration,
    consentGeneration = consentGeneration,
    tokenGeneration = TokenGeneration(tokenGeneration),
    policyVersion = policyVersion,
    state = DeliveryState.valueOf(state),
    attempt = attempt,
    manualRetryCount = manualRetryCount,
    nextDueAt = Instant.ofEpochMilli(dueAt),
    expiresAt = Instant.ofEpochMilli(expiresAt),
    leaseId = leaseId,
    leaseUntil = leaseUntil?.let(Instant::ofEpochMilli),
    ambiguity = ambiguity?.let(AmbiguityReason::valueOf),
    safeError = safeError,
    remoteMessageId = remoteMessageId,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
)

internal fun DeliveryRecord.toEntity(): DeliveryEntity = DeliveryEntity(
    id = id.value,
    eventId = eventId.value,
    approvalId = approvalId.value,
    approvalGeneration = approvalGeneration,
    consentGeneration = consentGeneration,
    tokenGeneration = tokenGeneration.value,
    policyVersion = policyVersion,
    state = state.name,
    attempt = attempt,
    manualRetryCount = manualRetryCount,
    dueAt = nextDueAt.toEpochMilli(),
    expiresAt = expiresAt.toEpochMilli(),
    leaseId = leaseId,
    leaseUntil = leaseUntil?.toEpochMilli(),
    ambiguity = ambiguity?.name,
    safeError = safeError,
    remoteMessageId = remoteMessageId,
    createdAt = createdAt.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
)

internal fun SmsRuleEntity.toDomain(
    identity: SenderKeyCodec.SenderIdentity,
): SenderRule = SenderRule(
    id = RuleId(id),
    key = SenderKey(
        kind = SenderKeyKind.valueOf(identity.kind),
        canonical = identity.canonical,
        region = identity.region,
    ),
    label = label,
    enabled = enabled,
    simScope = simScope,
    enabledAt = enabledAt?.let(Instant::ofEpochMilli),
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
)

internal fun SmsRuleEntity.senderIdentity(): SenderKeyCodec.SenderIdentity =
    SenderKeyCodec.SenderIdentity(senderKind, canonical = "", region = region)

internal fun EventEntity.toHistoryPayload(): ByteArray = payloadCiphertext

internal fun UpdateHistoryEntity.toDomain(): UpdateHistoryItem = UpdateHistoryItem(
    versionCode = candidateVersionCode,
    versionName = candidateVersionName,
    outcome = UpdateOutcome.valueOf(outcome),
    occurredAt = Instant.ofEpochMilli(occurredAt),
    safeFailure = safeFailure,
)

internal fun PrivateChatId.canonicalString(): String = value.toString()
