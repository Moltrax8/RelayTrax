package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PairingCandidate
import com.moltrax.relaytrax.domain.PairingSession
import com.moltrax.relaytrax.domain.PairingState
import com.moltrax.relaytrax.domain.PrivateChatId
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientApprovalDraft
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.RecipientStore
import java.time.Duration
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Explicit, local, in-memory pairing.
 *
 * One session at a time, five minutes, at most five candidates. A candidate is only a private
 * chat that sent `/start` after the session began; nothing is approved until the user confirms
 * it on this device. There is no background listener and the session never survives the process.
 *
 * Polling consumes bot-wide updates; running this on two devices at once cannot be detected,
 * which is a documented user procedure and not something enforced here.
 */
class PairingCoordinator(
    private val client: BotApiClient,
    private val tokens: TokenManager,
    private val recipients: RecipientStore,
    private val clock: Clock,
    private val ids: IdFactory,
) {
    private val mutex = Mutex()
    private var active: PairingSession? = null

    suspend fun begin(): Outcome<PairingSession> = mutex.withLock {
        expireIfNeeded()
        if (active != null) {
            return failure(FailureKind.CONFLICT, "A pairing session is already open")
        }
        withToken { secret ->
            when (val webhook = client.getWebhookInfo(secret)) {
                is Outcome.Failure -> return@withToken webhook
                is Outcome.Success -> if (webhook.value.configured) {
                    return@withToken failure(
                        FailureKind.CONFLICT,
                        "This bot has a webhook set; pairing would disturb it",
                    )
                }
            }
            val latest = when (val result = client.getUpdates(secret, -1, 1, 0, ALLOWED)) {
                is Outcome.Failure -> return@withToken result
                is Outcome.Success -> result.value.maxOfOrNull { it.updateId } ?: 0L
            }
            val now = clock.now()
            val session = PairingSession(
                id = ids.next().filter { it.isLetterOrDigit() || it in "-_" }.take(64).ifEmpty { "pairing" },
                startedAt = now,
                expiresAt = now.plus(Duration.ofMinutes(Limits.PAIRING_SESSION_MINUTES)),
                startUpdateId = latest,
                lastSeenUpdateId = latest,
                candidates = emptyList(),
                state = PairingState.ACTIVE,
            )
            active = session
            Outcome.Success(session)
        }
    }

    suspend fun poll(session: PairingSession): Outcome<PairingSession> = mutex.withLock {
        val current = checkActive(session) ?: return denied()
        if (!clock.now().isBefore(current.expiresAt)) {
            active = null
            return failure(FailureKind.EXPIRED, "The pairing session expired")
        }
        withToken { secret ->
            val updates = when (
                val result = client.getUpdates(secret, current.lastSeenUpdateId + 1, UPDATE_LIMIT, 0, ALLOWED)
            ) {
                is Outcome.Failure -> {
                    if (result.failure.kind == FailureKind.CONFLICT) active = null
                    return@withToken result
                }
                is Outcome.Success -> result.value
            }

            var lastSeen = current.lastSeenUpdateId
            val candidates = current.candidates.toMutableList()
            for (update in updates.sortedBy { it.updateId }) {
                lastSeen = maxOf(lastSeen, update.updateId)
                val candidate = update.toCandidate(current) ?: continue
                if (candidates.size < Limits.PAIRING_MAX_CANDIDATES && candidates.none { it.chatId == candidate.chatId }) {
                    candidates += candidate
                }
            }
            val next = current.copy(lastSeenUpdateId = lastSeen, candidates = candidates)
            active = next
            Outcome.Success(next)
        }
    }

    suspend fun confirmLocally(
        session: PairingSession,
        candidate: PairingCandidate,
    ): Outcome<RecipientApproval> = mutex.withLock {
        val current = checkActive(session) ?: return denied()
        if (!clock.now().isBefore(current.expiresAt)) {
            active = null
            return failure(FailureKind.EXPIRED, "The pairing session expired")
        }
        if (current.candidates.none { it.chatId == candidate.chatId }) {
            return failure(FailureKind.VALIDATION, "That chat did not ask to pair in this session")
        }

        val existing = recipients.list()
        val alreadyKnown = existing.any { it.privateChatId == candidate.chatId }
        if (!alreadyKnown && existing.count { it.state == ApprovalState.APPROVED } >= Limits.MAX_APPROVED_RECIPIENTS) {
            return failure(FailureKind.VALIDATION, "The recipient limit has been reached")
        }

        val approval = when (
            val result = recipients.upsertApproval(
                RecipientApprovalDraft(
                    id = null,
                    privateChatId = candidate.chatId,
                    displayName = candidate.displayName,
                    username = candidate.username,
                ),
            )
        ) {
            is Outcome.Failure -> return result
            is Outcome.Success -> result.value
        }
        acknowledge(current)
        active = null
        Outcome.Success(approval)
    }

    suspend fun cancel(session: PairingSession) {
        mutex.withLock {
            val current = checkActive(session) ?: return
            acknowledge(current)
            active = null
        }
    }

    private suspend fun acknowledge(session: PairingSession) {
        if (session.lastSeenUpdateId <= session.startUpdateId) return
        // Best effort: marks the updates this session read as consumed.
        withToken<Unit> { secret ->
            client.getUpdates(secret, session.lastSeenUpdateId + 1, 1, 0, ALLOWED)
            Outcome.Success(Unit)
        }
    }

    private fun checkActive(session: PairingSession): PairingSession? =
        active?.takeIf { it.id == session.id && it.state == PairingState.ACTIVE }

    private fun expireIfNeeded() {
        val current = active ?: return
        if (!clock.now().isBefore(current.expiresAt)) active = null
    }

    private fun TelegramUpdate.toCandidate(session: PairingSession): PairingCandidate? {
        val message = message ?: return null
        val from = message.from ?: return null
        if (message.chatType != "private" || from.isBot) return null
        if (message.date < session.startedAt.epochSecond) return null
        val command = message.text?.trim()?.substringBefore(' ')?.substringBefore('@')
        if (command != "/start") return null

        val name = listOfNotNull(message.chatFirstName, message.chatLastName)
            .joinToString(" ")
            .ifBlank { message.chatUsername ?: "Telegram user" }
            .filterNot { it.isISOControl() }
            .take(Limits.CHAT_DISPLAY_NAME_MAX)
            .ifBlank { "Telegram user" }
        return try {
            PairingCandidate(
                updateId = updateId,
                chatId = PrivateChatId(message.chatId),
                displayName = name,
                username = message.chatUsername?.filterNot { it.isISOControl() }?.take(64)?.ifBlank { null },
            )
        } catch (error: IllegalArgumentException) {
            null
        }
    }

    private suspend fun <T> withToken(block: suspend (Secret) -> Outcome<T>): Outcome<T> {
        val record = when (val current = tokens.current()) {
            is Outcome.Failure -> return current
            is Outcome.Success -> current.value
        }
        record.use { tokenRecord ->
            val secret = tokenRecord.useToken { Secret.copyOf(it) }
            try {
                return block(secret)
            } finally {
                secret.close()
            }
        }
    }

    private fun failure(kind: FailureKind, message: String): Outcome.Failure =
        Outcome.Failure(Failure(kind, message))

    private fun denied(): Outcome.Failure =
        failure(FailureKind.EXPIRED, "That pairing session is no longer valid")

    private companion object {
        val ALLOWED = listOf("message")
        const val UPDATE_LIMIT = 100
    }
}
