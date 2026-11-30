package com.moltrax.relaytrax.domain

import java.time.Instant

/** Validated bot identity. Only these three values cross out of the Telegram module. */
data class BotIdentity(
    val botId: Long,
    val username: String,
    val displayName: String,
) {
    init {
        require(botId > 0) { "bot id must be positive" }
        Validation.requireBounded(username, 1, Limits.BOT_USERNAME_MAX, "bot username")
        Validation.requireBounded(displayName, 1, Limits.CHAT_DISPLAY_NAME_MAX, "bot display name")
    }
}

/** Only whether a webhook is configured; the URL is never read into the app. */
data class WebhookInfo(val configured: Boolean)

enum class PairingState { ACTIVE, CONFIRMED, CANCELLED, EXPIRED, CONFLICT }

/** A private chat that sent `/start` during an open pairing session. */
data class PairingCandidate(
    val updateId: Long,
    val chatId: PrivateChatId,
    val displayName: String,
    val username: String?,
) {
    init {
        Validation.requireBounded(displayName, 1, Limits.CHAT_DISPLAY_NAME_MAX, "candidate name")
        username?.let { Validation.requireBounded(it, 1, 64, "candidate username") }
    }
}

/** In-memory only. Process death cancels it; nothing here is ever persisted. */
data class PairingSession(
    val id: String,
    val startedAt: Instant,
    val expiresAt: Instant,
    val startUpdateId: Long,
    val lastSeenUpdateId: Long,
    val candidates: List<PairingCandidate>,
    val state: PairingState,
) {
    init {
        Validation.requireSafeToken(id, 64, "pairing session id")
        require(candidates.size <= Limits.PAIRING_MAX_CANDIDATES) { "too many pairing candidates" }
        require(lastSeenUpdateId >= startUpdateId) { "last seen update precedes the start update" }
    }
}
