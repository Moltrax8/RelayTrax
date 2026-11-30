package com.moltrax.relaytrax.domain.testing

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.TokenRecord
import com.moltrax.relaytrax.domain.ports.AuthorityChangeBus
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.TokenRecordStore
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Bus that simply records what was emitted. */
class RecordingAuthorityChangeBus : AuthorityChangeBus {
    val changes = mutableListOf<AuthorityChange>()

    override fun emit(change: AuthorityChange) {
        changes += change
    }

    override fun observe(): Flow<AuthorityChange> = emptyFlow()
}

/** Keeps the token as raw bytes and hands out a fresh [TokenRecord] per read, like the vault. */
class InMemoryTokenRecordStore : TokenRecordStore {
    private var generation = 0L
    private var replacedAt: Instant = Instant.EPOCH
    private var token: ByteArray? = null
    var failWrites = false

    override suspend fun read(): Outcome<TokenRecord?> {
        val bytes = token ?: return Outcome.Success(null)
        return Outcome.Success(TokenRecord(TokenGeneration(generation), replacedAt, Secret.copyOf(bytes)))
    }

    override suspend fun write(record: TokenRecord): Outcome<Unit> {
        if (failWrites) return Outcome.Failure(Failure(FailureKind.STORAGE, "write failed"))
        record.useToken { bytes -> token = bytes.copyOf() }
        generation = record.generation.value
        replacedAt = record.replacedAt
        return Outcome.Success(Unit)
    }

    override suspend fun clear(): Outcome<Unit> {
        token = null
        generation = 0
        return Outcome.Success(Unit)
    }

    /** Test helper: seed an existing token without going through a manager. */
    fun seed(tokenText: String, generation: Long) {
        token = tokenText.toByteArray()
        this.generation = generation
    }

    fun tokenText(): String? = token?.toString(Charsets.UTF_8)
}

/** Same identity, generation and revocation rules as the Room store. */
class InMemoryRecipientStore(
    private val clock: Clock,
    private val bus: AuthorityChangeBus,
) : RecipientStore {
    private val rows = mutableListOf<RecipientApproval>()
    private var next = 1

    override suspend fun list(): List<RecipientApproval> = rows.toList()

    override suspend fun upsertApproval(draft: RecipientApprovalDraft): Outcome<RecipientApproval> {
        val now = clock.now()
        val index = rows.indexOfFirst { it.privateChatId == draft.privateChatId }
        val approval = if (index >= 0) {
            rows[index].copy(
                displayName = draft.displayName,
                username = draft.username,
                state = ApprovalState.APPROVED,
                generation = rows[index].generation + 1,
                approvedAt = now,
                revokedAt = null,
            ).also { rows[index] = it }
        } else {
            RecipientApproval(
                id = RecipientId("recipient-${next++}"),
                privateChatId = draft.privateChatId,
                displayName = draft.displayName,
                username = draft.username,
                state = ApprovalState.APPROVED,
                generation = 1,
                approvedAt = now,
                revokedAt = null,
            ).also { rows += it }
        }
        return Outcome.Success(approval)
    }

    override suspend fun revokeLocally(id: RecipientId): Outcome<AuthorityChange.ApprovalRevoked> {
        val index = rows.indexOfFirst { it.id == id }
        if (index < 0) return Outcome.Failure(Failure(FailureKind.NOT_FOUND, "no such recipient"))
        val revoked = rows[index].copy(
            state = ApprovalState.REVOKED,
            generation = rows[index].generation + 1,
            revokedAt = clock.now(),
        )
        rows[index] = revoked
        val change = AuthorityChange.ApprovalRevoked(id, revoked.generation)
        bus.emit(change)
        return Outcome.Success(change)
    }
}
