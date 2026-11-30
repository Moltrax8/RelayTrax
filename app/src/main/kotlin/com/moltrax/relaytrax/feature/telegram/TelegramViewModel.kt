package com.moltrax.relaytrax.feature.telegram

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.domain.ApprovalState
import com.moltrax.relaytrax.domain.ApprovedDestination
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PairingCandidate
import com.moltrax.relaytrax.domain.PairingSession
import com.moltrax.relaytrax.domain.RecipientApproval
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.domain.Secret
import com.moltrax.relaytrax.domain.SendOutcome
import com.moltrax.relaytrax.domain.TokenGeneration
import com.moltrax.relaytrax.domain.ports.RecipientStore
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.telegram.PairingCoordinator
import com.moltrax.relaytrax.telegram.SyntheticTestUseCase
import com.moltrax.relaytrax.telegram.TokenManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TelegramMessage {
    TOKEN_SAVED,
    TOKEN_INVALID,
    TOKEN_REJECTED,
    NETWORK,
    CONFLICT,
    FAILED,
    NO_TOKEN,
    WEBHOOK,
    SHARED_BOT,
    EXPIRED,
    APPROVED,
    LIMIT,
    REVOKED,
    TEST_SENT,
    TEST_RETRY,
    TEST_UNSURE,
    TEST_REFUSED,
}

data class RecipientItem(
    val id: RecipientId,
    val displayName: String,
    val username: String?,
    val revoked: Boolean,
)

data class TelegramState(
    val botUsername: String? = null,
    val tokenGeneration: Long = 0,
    val recipients: List<RecipientItem> = emptyList(),
    val pairing: PairingSession? = null,
    val busy: Boolean = false,
    val message: TelegramMessage? = null,
)

/**
 * Telegram setup state holder.
 *
 * The token is only ever held in a [Secret] for the duration of one call and is never part
 * of the state. Pairing is explicit: it starts on a tap, polls every two seconds, and a
 * candidate is approved only by a second, local tap.
 */
class TelegramViewModel(
    private val settings: SettingsStore,
    private val tokens: TokenManager,
    private val pairing: PairingCoordinator,
    private val recipients: RecipientStore,
    private val syntheticTest: SyntheticTestUseCase,
    private val pollIntervalMillis: Long = Limits.PAIRING_POLL_SECONDS * 1_000,
) : ViewModel() {

    private val _state = MutableStateFlow(TelegramState())
    val state: StateFlow<TelegramState> = _state.asStateFlow()

    private var pollJob: Job? = null

    init {
        viewModelScope.launch { refresh() }
    }

    suspend fun refresh() {
        val generation = (tokens.currentGeneration() as? Outcome.Success)?.value?.value ?: 0L
        val items = recipients.list().map {
            RecipientItem(it.id, it.displayName, it.username, it.state == ApprovalState.REVOKED)
        }
        _state.update {
            it.copy(
                botUsername = settings.get().botUsername,
                tokenGeneration = generation,
                recipients = items,
            )
        }
    }

    suspend fun saveToken(text: String): Outcome<TokenGeneration> {
        val secret = Secret.copyOf(text.trim().toByteArray(Charsets.UTF_8))
        _state.update { it.copy(busy = true, message = null) }
        val result = try {
            tokens.replaceAfterValidation(secret, TokenGeneration(_state.value.tokenGeneration))
        } finally {
            secret.close()
        }
        val message = when (result) {
            is Outcome.Success -> TelegramMessage.TOKEN_SAVED
            is Outcome.Failure -> when (result.failure.kind) {
                FailureKind.VALIDATION -> TelegramMessage.TOKEN_INVALID
                FailureKind.AUTHENTICATION -> TelegramMessage.TOKEN_REJECTED
                FailureKind.TRANSIENT_NETWORK, FailureKind.RATE_LIMIT -> TelegramMessage.NETWORK
                FailureKind.CONFLICT -> TelegramMessage.CONFLICT
                else -> TelegramMessage.FAILED
            }
        }
        refresh()
        _state.update { it.copy(busy = false, message = message) }
        return result
    }

    /** Opens a session and keeps polling until it ends, is cancelled or is confirmed. */
    fun startPairing() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            _state.update { it.copy(message = null) }
            when (val begun = pairing.begin()) {
                is Outcome.Failure -> {
                    _state.update { it.copy(message = messageFor(begun.failure.kind, begun.failure.safeMessage)) }
                    return@launch
                }
                is Outcome.Success -> _state.update { it.copy(pairing = begun.value) }
            }
            while (true) {
                delay(pollIntervalMillis)
                val current = _state.value.pairing ?: return@launch
                when (val polled = pairing.poll(current)) {
                    is Outcome.Success -> _state.update { it.copy(pairing = polled.value) }
                    is Outcome.Failure -> {
                        _state.update {
                            it.copy(pairing = null, message = messageFor(polled.failure.kind, polled.failure.safeMessage))
                        }
                        return@launch
                    }
                }
            }
        }
    }

    suspend fun confirm(candidate: PairingCandidate): Outcome<RecipientApproval> {
        val session = _state.value.pairing ?: return Outcome.Failure(
            com.moltrax.relaytrax.domain.Failure(FailureKind.EXPIRED, "No pairing session is open"),
        )
        val result = pairing.confirmLocally(session, candidate)
        when (result) {
            is Outcome.Success -> {
                pollJob?.cancel()
                _state.update { it.copy(pairing = null, message = TelegramMessage.APPROVED) }
            }
            is Outcome.Failure -> _state.update {
                it.copy(message = if (result.failure.kind == FailureKind.VALIDATION) TelegramMessage.LIMIT else TelegramMessage.EXPIRED)
            }
        }
        refresh()
        return result
    }

    suspend fun cancelPairing() {
        pollJob?.cancel()
        _state.value.pairing?.let { pairing.cancel(it) }
        _state.update { it.copy(pairing = null) }
    }

    suspend fun revoke(id: RecipientId) {
        val result = recipients.revokeLocally(id)
        _state.update {
            it.copy(message = if (result is Outcome.Success) TelegramMessage.REVOKED else TelegramMessage.FAILED)
        }
        refresh()
    }

    suspend fun sendTest(id: RecipientId): SendOutcome? {
        val approval = recipients.list().firstOrNull { it.id == id } ?: return null
        val destination = ApprovedDestination(
            approvalId = approval.id,
            chatId = approval.privateChatId,
            generation = approval.generation,
            expectedTokenGeneration = TokenGeneration(_state.value.tokenGeneration),
        )
        _state.update { it.copy(busy = true, message = null) }
        val outcome = syntheticTest.run(destination)
        _state.update {
            it.copy(
                busy = false,
                message = when (outcome) {
                    is SendOutcome.Sent -> TelegramMessage.TEST_SENT
                    is SendOutcome.Retryable -> TelegramMessage.TEST_RETRY
                    is SendOutcome.Ambiguous -> TelegramMessage.TEST_UNSURE
                    is SendOutcome.Permanent -> TelegramMessage.TEST_REFUSED
                },
            )
        }
        return outcome
    }

    private fun messageFor(kind: FailureKind, safeMessage: String): TelegramMessage = when (kind) {
        FailureKind.NOT_FOUND -> TelegramMessage.NO_TOKEN
        FailureKind.CONFLICT ->
            if (safeMessage.contains("webhook", ignoreCase = true)) TelegramMessage.WEBHOOK else TelegramMessage.SHARED_BOT
        FailureKind.EXPIRED -> TelegramMessage.EXPIRED
        FailureKind.AUTHENTICATION -> TelegramMessage.TOKEN_REJECTED
        FailureKind.TRANSIENT_NETWORK, FailureKind.RATE_LIMIT -> TelegramMessage.NETWORK
        else -> TelegramMessage.FAILED
    }

    override fun onCleared() {
        pollJob?.cancel()
    }
}
