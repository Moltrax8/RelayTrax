package com.moltrax.relaytrax.domain

import java.time.Instant

/**
 * Local consent for one feature.
 *
 * The implicit disabled default is `generation = 0`, `policyVersion = 0` and
 * `grantedAt = null`. A material change increments the generation; generations are never
 * reused.
 */
data class ConsentSnapshot(
    val feature: Feature,
    val enabled: Boolean,
    val generation: Long,
    val grantedAt: Instant?,
    val policyVersion: Int,
) {
    init {
        require(generation >= 0) { "consent generation must not be negative" }
        require(policyVersion >= 0) { "policy version must not be negative" }
        if (enabled) {
            require(grantedAt != null) { "enabled consent requires grantedAt" }
            require(policyVersion >= 1) { "enabled consent requires a policy version" }
        } else {
            require(grantedAt == null) { "disabled consent must not carry grantedAt" }
        }
    }
}

enum class ApprovalState { APPROVED, REVOKED }

data class RecipientApproval(
    val id: RecipientId,
    val privateChatId: PrivateChatId,
    val displayName: String,
    val username: String?,
    val state: ApprovalState,
    val generation: Long,
    val approvedAt: Instant,
    val revokedAt: Instant?,
) {
    init {
        Validation.requireBounded(displayName, 1, 128, "displayName")
        username?.let { Validation.requireBounded(it, 1, 64, "username") }
        require(generation >= 1) { "approval generation starts at 1" }
        require((state == ApprovalState.REVOKED) == (revokedAt != null)) {
            "revokedAt must be present exactly when the approval is revoked"
        }
    }
}

/**
 * Caller-supplied approval draft.
 *
 * A null [id] resolves an existing row by identity; a non-null [id] must match that
 * identity. The store allocates every generation from the persisted row.
 */
data class RecipientApprovalDraft(
    val id: RecipientId?,
    val privateChatId: PrivateChatId,
    val displayName: String,
    val username: String?,
) {
    init {
        Validation.requireBounded(displayName, 1, 128, "displayName")
        username?.let { Validation.requireBounded(it, 1, 64, "username") }
    }
}
