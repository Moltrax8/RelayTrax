package com.moltrax.relaytrax.data.repository

import androidx.room.withTransaction
import com.moltrax.relaytrax.data.db.RecipientIdentityCodec
import com.moltrax.relaytrax.data.db.RelayDatabase
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.FieldAad
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.FieldCipher
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.KeyUnavailableException
import com.moltrax.relaytrax.domain.ports.KeyedHasher
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.data.db.RecipientApprovalEntity

class RoomRecipientStore(
    private val database: RelayDatabase,
    private val cipher: FieldCipher,
    private val hasher: KeyedHasher,
    private val ids: IdFactory,
    private val clock: Clock,
    private val bus: AuthorityChangeBus,
) : RecipientStore {

    override suspend fun list(): List<RecipientApproval> =
        database.recipientApprovalDao().list().mapNotNull(::decrypt)

    override suspend fun upsertApproval(
        draft: RecipientApprovalDraft,
    ): Outcome<RecipientApproval> {
        val hash = try {
            hasher.hash(draft.privateChatId.value.toString())
        } catch (error: KeyUnavailableException) {
            return failure(FailureKind.SECRET_UNAVAILABLE, "Lookup key is unavailable")
        }

        return try {
            database.withTransaction {
                val draftId = draft.id
                val existing = database.recipientApprovalDao().findByHash(hash)
                if (existing != null && draftId != null && existing.id != draftId.value) {
                    return@withTransaction failure(
                        FailureKind.VALIDATION,
                        "Approval identity does not match",
                    )
                }
                if (existing == null && draftId != null) {
                    return@withTransaction failure(
                        FailureKind.VALIDATION,
                        "Approval identity does not match",
                    )
                }
                if (existing == null &&
                    database.recipientApprovalDao().countApproved() >= Limits.MAX_APPROVED_RECIPIENTS
                ) {
                    return@withTransaction failure(
                        FailureKind.VALIDATION,
                        "Approved recipient limit reached",
                    )
                }

                val id = existing?.id ?: draftId?.value ?: ids.next()
                val identity = RecipientIdentityCodec.Identity(
                    privateChatId = draft.privateChatId,
                    displayName = draft.displayName,
                    username = draft.username,
                )
                val ciphertext = when (
                    val encrypted = cipher.encrypt(
                        RecipientIdentityCodec.encode(identity),
                        FieldAad(IDENTITY_ALIAS, TABLE, id),
                    )
                ) {
                    is Outcome.Failure -> return@withTransaction encrypted
                    is Outcome.Success -> encrypted.value
                }
                val now = clock.now()
                val entity = RecipientApprovalEntity(
                    id = id,
                    chatIdHash = hash,
                    identityCiphertext = ciphertext,
                    state = "APPROVED",
                    generation = (existing?.generation ?: 0) + 1,
                    approvedAt = now.toEpochMilli(),
                    revokedAt = null,
                    updatedAt = now.toEpochMilli(),
                )
                if (existing == null) {
                    database.recipientApprovalDao().insert(entity)
                } else if (database.recipientApprovalDao().update(entity) == 0) {
                    return@withTransaction failure(
                        FailureKind.CONFLICT,
                        "Approval changed concurrently",
                    )
                }
                val approval = entity.toDomain(identity)
                Outcome.Success(approval)
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (error: KeyUnavailableException) {
            failure(FailureKind.SECRET_UNAVAILABLE, "Lookup key is unavailable")
        } catch (error: Exception) {
            failure(FailureKind.STORAGE, "Approval could not be saved")
        }
    }

    override suspend fun revokeLocally(
        id: RecipientId,
    ): Outcome<AuthorityChange.ApprovalRevoked> {
        var change: AuthorityChange.ApprovalRevoked? = null
        val result = try {
            database.withTransaction {
                val existing = database.recipientApprovalDao().findById(id.value)
                    ?: return@withTransaction failure(FailureKind.NOT_FOUND, "Approval not found")
                if (existing.state == "REVOKED") {
                    return@withTransaction Outcome.Success(
                        AuthorityChange.ApprovalRevoked(id, existing.generation),
                    )
                }
                val now = clock.now()
                val next = existing.copy(
                    state = "REVOKED",
                    generation = existing.generation + 1,
                    revokedAt = now.toEpochMilli(),
                    updatedAt = now.toEpochMilli(),
                )
                if (database.recipientApprovalDao().update(next) == 0) {
                    return@withTransaction failure(
                        FailureKind.CONFLICT,
                        "Approval changed concurrently",
                    )
                }
                val revoked = AuthorityChange.ApprovalRevoked(id, next.generation)
                change = revoked
                Outcome.Success(revoked)
            }
        } catch (cancellation: kotlinx.coroutines.CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            failure(FailureKind.STORAGE, "Approval could not be revoked")
        }

        if (result is Outcome.Success) {
            change?.let(bus::emit)
        }
        return result
    }

    private fun decrypt(entity: RecipientApprovalEntity): RecipientApproval? {
        val decrypted = cipher.decrypt(
            entity.identityCiphertext,
            FieldAad(IDENTITY_ALIAS, TABLE, entity.id),
        )
        val identity = (decrypted as? Outcome.Success)?.value?.let(RecipientIdentityCodec::decode)
            ?: return null
        return runCatching { entity.toDomain(identity) }.getOrNull()
    }

    private companion object {
        const val IDENTITY_ALIAS = "recipient.identity"
        const val TABLE = "recipient_approvals"
    }
}
