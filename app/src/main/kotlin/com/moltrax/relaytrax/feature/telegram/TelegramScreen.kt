package com.moltrax.relaytrax.feature.telegram

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.PairingCandidate
import com.moltrax.relaytrax.domain.RecipientId
import com.moltrax.relaytrax.ui.ConfirmationDialog
import kotlinx.coroutines.launch

@Composable
fun TelegramRoute(viewModel: TelegramViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    TelegramContent(
        state = state,
        onSaveToken = { scope.launch { viewModel.saveToken(it) } },
        onStartPairing = viewModel::startPairing,
        onCancelPairing = { scope.launch { viewModel.cancelPairing() } },
        onConfirm = { scope.launch { viewModel.confirm(it) } },
        onRevoke = { scope.launch { viewModel.revoke(it) } },
        onSendTest = { scope.launch { viewModel.sendTest(it) } },
        modifier = modifier,
    )
}

@Composable
fun TelegramContent(
    state: TelegramState,
    onSaveToken: (String) -> Unit,
    onStartPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onConfirm: (PairingCandidate) -> Unit,
    onRevoke: (RecipientId) -> Unit,
    onSendTest: (RecipientId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.telegram_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        messageResource(state.message)?.let {
            Text(stringResource(it), style = MaterialTheme.typography.bodyLarge)
        }

        TokenSection(state = state, onSave = onSaveToken)
        RecipientsSection(state = state, onRevoke = onRevoke, onSendTest = onSendTest)
        PairingSection(
            state = state,
            onStart = onStartPairing,
            onCancel = onCancelPairing,
            onConfirm = onConfirm,
        )
    }
}

@Composable
private fun TokenSection(state: TelegramState, onSave: (String) -> Unit) {
    var token by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.telegram_bot_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                state.botUsername?.let { stringResource(R.string.telegram_bot_current, it) }
                    ?: stringResource(R.string.telegram_bot_none),
            )
            Text(stringResource(R.string.telegram_token_hint), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text(stringResource(R.string.telegram_token_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { if (state.tokenGeneration > 0) confirming = true else { onSave(token); token = "" } },
                enabled = token.isNotBlank() && !state.busy,
            ) { Text(stringResource(R.string.telegram_token_validate)) }
        }
    }

    if (confirming) {
        ConfirmationDialog(
            title = stringResource(R.string.telegram_rotate_title),
            message = stringResource(R.string.telegram_rotate_body),
            confirmLabel = stringResource(R.string.telegram_rotate_confirm),
            dismissLabel = stringResource(R.string.telegram_cancel),
            onConfirm = {
                confirming = false
                onSave(token)
                token = ""
            },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun RecipientsSection(
    state: TelegramState,
    onRevoke: (RecipientId) -> Unit,
    onSendTest: (RecipientId) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.telegram_recipients_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (state.recipients.isEmpty()) {
                Text(stringResource(R.string.telegram_no_recipients))
            }
            state.recipients.forEach { item ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.displayName + (item.username?.let { " (@$it)" } ?: ""))
                    if (item.revoked) {
                        Text(stringResource(R.string.telegram_revoked), style = MaterialTheme.typography.labelLarge)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onSendTest(item.id) },
                                enabled = !state.busy && state.tokenGeneration > 0,
                            ) { Text(stringResource(R.string.telegram_send_test)) }
                            OutlinedButton(onClick = { onRevoke(item.id) }) {
                                Text(stringResource(R.string.telegram_revoke))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingSection(
    state: TelegramState,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: (PairingCandidate) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.telegram_pair_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            val session = state.pairing
            if (session == null) {
                Text(stringResource(R.string.telegram_pair_shared_bot), style = MaterialTheme.typography.bodySmall)
                Button(onClick = onStart, enabled = state.tokenGeneration > 0 && !state.busy) {
                    Text(stringResource(R.string.telegram_pair_begin))
                }
            } else {
                Text(stringResource(R.string.telegram_pair_waiting))
                session.candidates.forEach { candidate ->
                    Button(onClick = { onConfirm(candidate) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.telegram_pair_candidate, candidate.displayName))
                    }
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.align(Alignment.Start)) {
                    Text(stringResource(R.string.telegram_pair_cancel))
                }
            }
        }
    }
}

private fun messageResource(message: TelegramMessage?): Int? = when (message) {
    TelegramMessage.TOKEN_SAVED -> R.string.telegram_msg_token_saved
    TelegramMessage.TOKEN_INVALID -> R.string.telegram_msg_token_invalid
    TelegramMessage.TOKEN_REJECTED -> R.string.telegram_msg_token_rejected
    TelegramMessage.NETWORK -> R.string.telegram_msg_network
    TelegramMessage.CONFLICT -> R.string.telegram_msg_conflict
    TelegramMessage.FAILED -> R.string.telegram_msg_failed
    TelegramMessage.NO_TOKEN -> R.string.telegram_msg_no_token
    TelegramMessage.WEBHOOK -> R.string.telegram_msg_webhook
    TelegramMessage.SHARED_BOT -> R.string.telegram_msg_shared_bot
    TelegramMessage.EXPIRED -> R.string.telegram_msg_expired
    TelegramMessage.APPROVED -> R.string.telegram_msg_approved
    TelegramMessage.LIMIT -> R.string.telegram_msg_limit
    TelegramMessage.REVOKED -> R.string.telegram_msg_revoked
    TelegramMessage.TEST_SENT -> R.string.telegram_msg_test_sent
    TelegramMessage.TEST_RETRY -> R.string.telegram_msg_test_retry
    TelegramMessage.TEST_UNSURE -> R.string.telegram_msg_test_unsure
    TelegramMessage.TEST_REFUSED -> R.string.telegram_msg_test_refused
    null -> null
}
