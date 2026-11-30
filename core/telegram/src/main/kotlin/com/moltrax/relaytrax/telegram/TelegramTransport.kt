package com.moltrax.relaytrax.telegram

import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.format.NoticeFormatter
import com.moltrax.relaytrax.domain.ports.NotificationTransport

/**
 * Sends one formatted notice through the Bot API.
 *
 * Before any request it checks that the destination was approved under the current token
 * generation. Success needs a valid acknowledgement; a timeout or an unreadable reply is
 * reported as ambiguous so a caller never blindly resends it.
 */
class TelegramTransport(
    private val client: BotApiClient,
    private val tokens: TokenManager,
    private val zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
) : NotificationTransport {

    override suspend fun send(notice: SafeNotice, destination: ApprovedDestination): SendOutcome {
        val text = when (val formatted = NoticeFormatter.format(notice, zone())) {
            is Outcome.Failure -> return SendOutcome.Permanent(formatted.failure)
            is Outcome.Success -> formatted.value
        }

        val record = when (val current = tokens.current()) {
            is Outcome.Failure -> return SendOutcome.Permanent(current.failure)
            is Outcome.Success -> current.value
        }
        record.use { tokenRecord ->
            if (tokenRecord.generation != destination.expectedTokenGeneration) {
                return SendOutcome.Permanent(
                    Failure(FailureKind.CONFLICT, "The bot token changed after this recipient was approved"),
                )
            }
            val secret = tokenRecord.useToken { Secret.copyOf(it) }
            return try {
                map(client.sendMessage(secret, destination.chatId.value, text))
            } finally {
                secret.close()
            }
        }
    }

    private fun map(result: ApiResult<String>): SendOutcome = when (result) {
        is ApiResult.Ok -> SendOutcome.Sent(result.value)
        is ApiResult.Err -> {
            val error = result.error
            val failure = error.toFailure()
            when {
                error.ambiguity != null -> SendOutcome.Ambiguous(error.ambiguity, failure)
                error.kind == FailureKind.RATE_LIMIT -> SendOutcome.Retryable(failure, error.retryAfter)
                error.kind == FailureKind.TRANSIENT_NETWORK -> SendOutcome.Retryable(failure, null)
                else -> SendOutcome.Permanent(failure)
            }
        }
    }
}
