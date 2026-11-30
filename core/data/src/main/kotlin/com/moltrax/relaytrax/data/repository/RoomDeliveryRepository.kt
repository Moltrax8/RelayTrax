package com.moltrax.relaytrax.data.repository

import androidx.room.withTransaction
import com.moltrax.relaytrax.data.db.DeliveryEntity
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.AmbiguityReason
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.DeliveryAuthority
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryRecord
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FanoutResult
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.Validation
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.DeliveryRepository
import com.moltrax.relaytrax.domain.ports.EventRepository
import com.moltrax.relaytrax.domain.ports.IdFactory
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant

class RoomDeliveryRepository(
    private val database: RelayDatabase,
    private val events: EventRepository,
    private val ids: IdFactory,
    private val clock: Clock,
) : DeliveryRepository {

    override suspend fun enqueueAll(
        notice: SafeNotice,
        authorities: List<DeliveryAuthority>,
        now: Instant,
    ): Outcome<FanoutResult> {
        if (authorities.isEmpty()) {
            return Outcome.Success(
                FanoutResult.Rejected(Failure(FailureKind.NO_RECIPIENT, "No approved recipient")),
            )
        }
        if (authorities.size > Limits.MAX_OUTSTANDING_DELIVERIES) {
            return Outcome.Success(
                FanoutResult.Rejected(Failure(FailureKind.QUEUE_FULL, "Delivery queue is full")),
            )
        }

        return try {
            database.withTransaction {
                if (database.deliveryDao().countOutstanding() + authorities.size >
                    Limits.MAX_OUTSTANDING_DELIVERIES
                ) {
                    return@withTransaction Outcome.Success(
                        FanoutResult.Rejected(
                            Failure(FailureKind.QUEUE_FULL, "Delivery queue is full"),
                        ),
                    )
                }
                val rejection = validateAuthorities(notice, authorities)
                if (rejection != null) {
                    return@withTransaction Outcome.Success(FanoutResult.Rejected(rejection))
                }

                when (val inserted = events.insertIfAbsent(notice)) {
                    is Outcome.Failure -> {
                        if (inserted.failure.kind == FailureKind.CONFLICT) {
                            return@withTransaction Outcome.Success(
                                FanoutResult.Rejected(inserted.failure),
                            )
                        }
                        throw StorageRollback(inserted.failure)
                    }
                    is Outcome.Success -> Unit
                }

                val nowMillis = now.toEpochMilli()
                val expiresAt = now.plus(Duration.ofDays(Limits.DELIVERY_EXPIRY_DAYS))
                    .toEpochMilli()
                val perRecipient = LinkedHashMap<RecipientId, DeliveryId>()
                for (authority in authorities) {
                    val existing = database.deliveryDao().findByEventAndApproval(
                        notice.eventId.value,
                        authority.approvalId.value,
                    )
                    if (existing != null) {
                        perRecipient[authority.approvalId] = DeliveryId(existing.id)
                        continue
                    }
                    val deliveryId = ids.next()
                    database.deliveryDao().insert(
                        DeliveryEntity(
                            id = deliveryId,
                            eventId = notice.eventId.value,
                            approvalId = authority.approvalId.value,
                            approvalGeneration = authority.approvalGeneration,
                            consentGeneration = authority.consentGeneration,
                            tokenGeneration = authority.tokenGeneration.value,
                            policyVersion = authority.policyVersion,
                            state = DeliveryState.PENDING.name,
                            attempt = 0,
                            manualRetryCount = 0,
                            dueAt = nowMillis,
                            expiresAt = expiresAt,
                            leaseId = null,
                            leaseUntil = null,
                            ambiguity = null,
                            safeError = null,
                            remoteMessageId = null,
                            createdAt = nowMillis,
                            updatedAt = nowMillis,
                        ),
                    )
                    perRecipient[authority.approvalId] = DeliveryId(deliveryId)
                }
                Outcome.Success(FanoutResult.Enqueued(perRecipient))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (rollback: StorageRollback) {
            Outcome.Failure(rollback.failure)
        } catch (error: Exception) {
            failure(FailureKind.STORAGE, "Delivery could not be enqueued")
        }
    }

    override suspend fun get(id: DeliveryId): Outcome<DeliveryRecord> {
        val entity = database.deliveryDao().findById(id.value)
            ?: return failure(FailureKind.NOT_FOUND, "Delivery not found")
        val feature = database.eventDao().featureOf(entity.eventId)
            ?.let { runCatching { Feature.valueOf(it) }.getOrNull() }
            ?: return failure(FailureKind.STORAGE, "Delivery event is missing")
        return runCatching { Outcome.Success(entity.toDomain(feature)) }
            .getOrElse { failure(FailureKind.STORAGE, "Delivery could not be read") }
    }

    override suspend fun claimDue(
        now: Instant,
        leaseId: String,
        leaseDuration: Duration,
        limit: Int,
    ): List<DeliveryRecord> {
        if (limit <= 0) return emptyList()
        Validation.requireSafeToken(leaseId, 64, "leaseId")
        val bounded = limit.coerceAtMost(Limits.HISTORY_PAGE_MAX)
        val nowMillis = now.toEpochMilli()
        val leaseUntil = now.plus(leaseDuration).toEpochMilli()
        return database.withTransaction {
            database.deliveryDao().due(nowMillis, bounded).mapNotNull { entity ->
                if (database.deliveryDao()
                        .markSending(entity.id, leaseId, leaseUntil, nowMillis) != 1
                ) {
                    return@mapNotNull null
                }
                val feature = database.eventDao().featureOf(entity.eventId)
                    ?.let { runCatching { Feature.valueOf(it) }.getOrNull() }
                    ?: return@mapNotNull null
                runCatching {
                    entity.copy(
                        state = DeliveryState.SENDING.name,
                        leaseId = leaseId,
                        leaseUntil = leaseUntil,
                        updatedAt = nowMillis,
                    ).toDomain(feature)
                }.getOrNull()
            }
        }
    }

    override suspend fun recoverStale(now: Instant): Outcome<Int> = try {
        Outcome.Success(
            database.withTransaction {
                database.deliveryDao().recoverStale(now.toEpochMilli())
            },
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Stale deliveries could not be recovered")
    }

    override suspend fun cancelInvalidated(
        change: AuthorityChange,
        now: Instant,
    ): Outcome<Int> = try {
        val nowMillis = now.toEpochMilli()
        val affected = database.withTransaction {
            when (change) {
                is AuthorityChange.ConsentChanged ->
                    database.deliveryDao().cancelPendingForFeature(change.feature.name, nowMillis) +
                        database.deliveryDao()
                            .ambiguousSendingForFeature(change.feature.name, nowMillis)
                is AuthorityChange.ApprovalRevoked ->
                    database.deliveryDao().cancelPendingForApproval(change.approvalId.value, nowMillis) +
                        database.deliveryDao()
                            .ambiguousSendingForApproval(change.approvalId.value, nowMillis)
                is AuthorityChange.TokenReplaced ->
                    database.deliveryDao()
                        .cancelPendingForToken(change.oldGeneration.value, nowMillis) +
                        database.deliveryDao()
                            .ambiguousSendingForToken(change.oldGeneration.value, nowMillis)
                is AuthorityChange.PolicyChanged ->
                    database.deliveryDao().cancelPendingForPolicy(change.newVersion, nowMillis) +
                        database.deliveryDao().ambiguousSendingForPolicy(change.newVersion, nowMillis)
                AuthorityChange.MonitoringStopped ->
                    database.deliveryDao().cancelAllPending(nowMillis) +
                        database.deliveryDao().ambiguousAllSending(nowMillis)
            }
        }
        Outcome.Success(affected)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Invalidated deliveries could not be cancelled")
    }

    override suspend fun countOutstanding(): Int = database.deliveryDao().countOutstanding()

    override suspend fun expireDue(now: Instant): Outcome<Int> = try {
        Outcome.Success(database.withTransaction { database.deliveryDao().expireDue(now.toEpochMilli()) })
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Expired deliveries could not be updated")
    }

    override suspend fun cancelStaleToken(current: TokenGeneration, now: Instant): Outcome<Int> = try {
        val nowMillis = now.toEpochMilli()
        Outcome.Success(
            database.withTransaction {
                database.deliveryDao().cancelPendingNotToken(current.value, nowMillis) +
                    database.deliveryDao().ambiguousSendingNotToken(current.value, nowMillis)
            },
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Stale-token deliveries could not be cancelled")
    }

    override suspend fun nextDueAt(): Instant? =
        database.deliveryDao().nextDueAt()?.let(Instant::ofEpochMilli)

    override suspend fun save(
        record: DeliveryRecord,
        expectedUpdatedAt: Instant,
    ): Outcome<Unit> = try {
        database.withTransaction {
            val current = database.deliveryDao().findById(record.id.value)
                ?: return@withTransaction failure(FailureKind.NOT_FOUND, "Delivery not found")
            if (current.updatedAt != expectedUpdatedAt.toEpochMilli()) {
                return@withTransaction failure(
                    FailureKind.CONFLICT,
                    "Delivery changed concurrently",
                )
            }
            val feature = database.eventDao().featureOf(record.eventId.value)
            if (feature != record.feature.name) {
                return@withTransaction failure(
                    FailureKind.VALIDATION,
                    "Delivery feature does not match its event",
                )
            }
            if (database.deliveryDao().update(record.toEntity()) == 0) {
                failure(FailureKind.CONFLICT, "Delivery changed concurrently")
            } else {
                Outcome.Success(Unit)
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Delivery could not be saved")
    }

    override suspend fun complete(
        id: DeliveryId,
        leaseId: String,
        outcome: SendOutcome,
    ): Outcome<Unit> = try {
        database.withTransaction {
            val current = database.deliveryDao().findById(id.value)
                ?: return@withTransaction failure(FailureKind.NOT_FOUND, "Delivery not found")
            if (current.state != DeliveryState.SENDING.name || current.leaseId != leaseId) {
                return@withTransaction failure(
                    FailureKind.CONFLICT,
                    "Delivery lease is no longer active",
                )
            }
            val now = clock.now()
            val nowMillis = now.toEpochMilli()
            val next = when (outcome) {
                is SendOutcome.Sent -> current.copy(
                    state = DeliveryState.SENT.name,
                    attempt = current.attempt + 1,
                    leaseId = null,
                    leaseUntil = null,
                    ambiguity = null,
                    safeError = null,
                    remoteMessageId = outcome.remoteMessageId,
                    updatedAt = nowMillis,
                )
                is SendOutcome.Retryable -> {
                    val attempt = current.attempt + 1
                    val delay = (outcome.retryAfter?.toMillis()
                        ?: (Limits.RETRY_BASE_SECONDS * 1_000))
                        .coerceAtLeast(0)
                    val dueAt = if (delay > Long.MAX_VALUE - nowMillis) {
                        Long.MAX_VALUE
                    } else {
                        nowMillis + delay
                    }
                    val exhausted = attempt >= Limits.MAX_AUTOMATIC_ATTEMPTS ||
                        dueAt >= current.expiresAt
                    current.copy(
                        state = if (exhausted) {
                            DeliveryState.FAILED.name
                        } else {
                            DeliveryState.RETRYING.name
                        },
                        attempt = attempt,
                        dueAt = dueAt.coerceAtMost(current.expiresAt),
                        leaseId = null,
                        leaseUntil = null,
                        safeError = outcome.failure.safeMessage,
                        updatedAt = nowMillis,
                    )
                }
                is SendOutcome.Permanent -> current.copy(
                    state = DeliveryState.FAILED.name,
                    attempt = current.attempt + 1,
                    leaseId = null,
                    leaseUntil = null,
                    safeError = outcome.failure.safeMessage,
                    updatedAt = nowMillis,
                )
                is SendOutcome.Ambiguous -> current.copy(
                    state = DeliveryState.AMBIGUOUS.name,
                    attempt = current.attempt + 1,
                    leaseId = null,
                    leaseUntil = null,
                    ambiguity = outcome.reason.name,
                    safeError = outcome.failure.safeMessage,
                    updatedAt = nowMillis,
                )
            }
            if (database.deliveryDao().update(next) == 0) {
                failure(FailureKind.CONFLICT, "Delivery changed concurrently")
            } else {
                Outcome.Success(Unit)
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        failure(FailureKind.STORAGE, "Delivery completion could not be stored")
    }

    private suspend fun validateAuthorities(
        notice: SafeNotice,
        authorities: List<DeliveryAuthority>,
    ): Failure? {
        val consent = database.consentDao().find(notice.feature.name)
        for (authority in authorities) {
            val approval = database.recipientApprovalDao().findById(authority.approvalId.value)
                ?: return Failure(FailureKind.VALIDATION, "Delivery authority is stale")
            if (approval.state != "APPROVED" ||
                approval.generation != authority.approvalGeneration
            ) {
                return Failure(FailureKind.VALIDATION, "Delivery authority is stale")
            }
            if (consent == null ||
                !consent.enabled ||
                consent.generation != authority.consentGeneration ||
                consent.policyVersion != authority.policyVersion
            ) {
                return Failure(FailureKind.VALIDATION, "Delivery authority is stale")
            }
            if (authority.policyVersion != notice.policyVersion ||
                authority.tokenGeneration.value < 1
            ) {
                return Failure(FailureKind.VALIDATION, "Delivery authority is stale")
            }
        }
        return null
    }

    private class StorageRollback(val failure: Failure) : RuntimeException()
}
