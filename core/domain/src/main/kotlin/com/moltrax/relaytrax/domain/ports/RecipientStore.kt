package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.AuthorityChange
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.RecipientId

/**
 * Local recipient approvals.
 *
 * A matching identity is reused even when the draft id is null; a non-null draft id must
 * match the identity. Re-approval clears revocation and increments the stored generation.
 */
interface RecipientStore {
    suspend fun list(): List<RecipientApproval>
    suspend fun upsertApproval(draft: RecipientApprovalDraft): Outcome<RecipientApproval>
    suspend fun revokeLocally(id: RecipientId): Outcome<AuthorityChange.ApprovalRevoked>
}
