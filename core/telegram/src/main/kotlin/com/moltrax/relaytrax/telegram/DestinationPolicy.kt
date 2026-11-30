package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RecipientApproval

/**
 * Whether an approval may still be used. Pairing only ever admits private chats and stores
 * them as `PrivateChatId`, so a non-private destination cannot reach this check at all.
 */
object DestinationPolicy {

    fun check(approval: RecipientApproval?, expectedGeneration: Long): Outcome<Unit> = when {
        approval == null ->
            Outcome.Failure(Failure(FailureKind.NO_RECIPIENT, "That recipient is not approved"))
        approval.state == ApprovalState.REVOKED ->
            Outcome.Failure(Failure(FailureKind.PERMANENT_DESTINATION, "That recipient was revoked"))
        approval.generation != expectedGeneration ->
            Outcome.Failure(Failure(FailureKind.CONFLICT, "That approval is out of date"))
        else -> Outcome.Success(Unit)
    }
}
