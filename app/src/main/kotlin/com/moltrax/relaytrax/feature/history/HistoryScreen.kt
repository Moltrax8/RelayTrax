package com.moltrax.relaytrax.feature.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.delivery.AmbiguousResolution
import com.moltrax.relaytrax.domain.DeliveryId
import com.moltrax.relaytrax.domain.DeliveryState
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.HistoryFilter
import com.moltrax.relaytrax.domain.HistoryItem
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.ui.ConfirmationDialog
import com.moltrax.relaytrax.ui.StatusChip
import com.moltrax.relaytrax.ui.StatusTone
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

enum class HistoryChoice { ALL, SMS, CALLS, SENT, WAITING, REVIEW, FAILED }

private fun HistoryChoice.toFilter() = when (this) {
    HistoryChoice.ALL -> HistoryFilter(null, null, null, null, null)
    HistoryChoice.SMS -> HistoryFilter(Feature.SMS_NOTICE, null, null, null, null)
    HistoryChoice.CALLS -> HistoryFilter(Feature.CALL_SUMMARY, null, null, null, null)
    HistoryChoice.SENT -> HistoryFilter(null, DeliveryState.SENT, null, null, null)
    HistoryChoice.WAITING -> HistoryFilter(null, DeliveryState.PENDING, null, null, null)
    HistoryChoice.REVIEW -> HistoryFilter(null, DeliveryState.AMBIGUOUS, null, null, null)
    HistoryChoice.FAILED -> HistoryFilter(null, DeliveryState.FAILED, null, null, null)
}

@Composable
fun HistoryRoute(viewModel: HistoryViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf(HistoryChoice.ALL) }
    var selectedId by remember { mutableStateOf<DeliveryId?>(null) }
    val selected = state.items.firstOrNull { it.id == selectedId }

    BackHandler(enabled = selected != null) { selectedId = null }

    if (selected != null) {
        HistoryDetailScreen(
            item = selected,
            message = state.message,
            onBack = { selectedId = null },
            onRetry = { ack -> scope.launch { viewModel.requestRetry(selected.id, ack) } },
            onResolve = { resolution -> scope.launch { viewModel.resolveAmbiguous(selected.id, resolution) } },
            onCancel = { scope.launch { viewModel.cancel(selected.id) } },
            modifier = modifier,
        )
    } else {
        HistoryContent(
            state = state,
            choice = choice,
            onChoice = {
                choice = it
                scope.launch { viewModel.setFilter(it.toFilter()) }
            },
            onLoadMore = { scope.launch { viewModel.loadMore() } },
            onSelect = { selectedId = it.id },
            onClear = { scope.launch { viewModel.clearFinished() } },
            modifier = modifier,
        )
    }
}

@Composable
fun HistoryContent(
    state: HistoryUiState,
    choice: HistoryChoice,
    onChoice: (HistoryChoice) -> Unit,
    onLoadMore: () -> Unit,
    onSelect: (HistoryItem) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.history_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        StatsCard(state.stats)
        historyMessage(state.message)?.let { Text(stringResource(it)) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ChoiceChip(choice, HistoryChoice.ALL, R.string.history_filter_all, onChoice)
            ChoiceChip(choice, HistoryChoice.SMS, R.string.history_filter_sms, onChoice)
            ChoiceChip(choice, HistoryChoice.CALLS, R.string.history_filter_calls, onChoice)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ChoiceChip(choice, HistoryChoice.SENT, R.string.history_filter_sent, onChoice)
            ChoiceChip(choice, HistoryChoice.WAITING, R.string.history_filter_waiting, onChoice)
            ChoiceChip(choice, HistoryChoice.REVIEW, R.string.history_filter_review, onChoice)
            ChoiceChip(choice, HistoryChoice.FAILED, R.string.history_filter_failed, onChoice)
        }

        if (state.loaded && state.items.isEmpty()) {
            Text(
                stringResource(
                    if (choice == HistoryChoice.ALL) R.string.history_empty else R.string.history_empty_filtered,
                ),
            )
        }
        state.items.forEach { item -> HistoryRow(item, onClick = { onSelect(item) }) }
        if (state.nextCursor != null) {
            OutlinedButton(onClick = onLoadMore, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.history_load_more))
            }
        }

        OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.history_clear))
        }
    }

    if (confirmClear) {
        ConfirmationDialog(
            title = stringResource(R.string.history_clear_confirm_title),
            message = stringResource(R.string.history_clear_confirm_body),
            confirmLabel = stringResource(R.string.history_confirm),
            dismissLabel = stringResource(R.string.history_dismiss),
            onConfirm = {
                confirmClear = false
                onClear()
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun StatsCard(stats: LocalStats) {
    val waiting = stats.pending + stats.sending + stats.retrying
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.history_stats_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.history_stat_sent, stats.sent))
            Text(stringResource(R.string.history_stat_waiting, waiting))
            Text(stringResource(R.string.history_stat_review, stats.ambiguous))
            Text(stringResource(R.string.history_stat_failed, stats.failed))
            Text(stringResource(R.string.history_stat_other, stats.cancelled + stats.expired))
            Text(stringResource(R.string.history_stats_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ChoiceChip(current: HistoryChoice, value: HistoryChoice, label: Int, onChoice: (HistoryChoice) -> Unit) {
    FilterChip(selected = current == value, onClick = { onChoice(value) }, label = { Text(stringResource(label)) })
}

@Composable
private fun HistoryRow(item: HistoryItem, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.recipientLabel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                val (label, tone) = statePresentation(item.state)
                StatusChip(stringResource(label), tone)
            }
            Text(formatTime(item), style = MaterialTheme.typography.bodySmall)
            item.safeError?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
fun HistoryDetailScreen(
    item: HistoryItem,
    message: HistoryMessage?,
    onBack: () -> Unit,
    onRetry: (Boolean) -> Unit,
    onResolve: (AmbiguousResolution) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dialog by remember { mutableStateOf<DetailDialog?>(null) }
    var acknowledged by remember { mutableStateOf(false) }
    val ambiguous = item.state == DeliveryState.AMBIGUOUS
    val cancellable = item.state == DeliveryState.PENDING || item.state == DeliveryState.RETRYING ||
        item.state == DeliveryState.SENDING

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.history_detail_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        val (label, tone) = statePresentation(item.state)
        StatusChip(stringResource(label), tone)
        Text(stringResource(R.string.history_detail_recipient, item.recipientLabel))
        Text(stringResource(R.string.history_detail_device, item.deviceLabel))
        Text(stringResource(R.string.history_detail_time, formatTime(item)))
        item.safeError?.let { Text(stringResource(R.string.history_detail_error, it)) }
        if (ambiguous) Text(stringResource(R.string.history_detail_ambiguous))
        historyMessage(message)?.let { Text(stringResource(it)) }

        if (item.canRetry) {
            Button(onClick = { acknowledged = false; dialog = DetailDialog.RETRY }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.history_retry))
            }
        }
        if (ambiguous) {
            OutlinedButton(onClick = { dialog = DetailDialog.RESOLVE_FAILED }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.history_resolve_failed))
            }
            OutlinedButton(onClick = { dialog = DetailDialog.RESOLVE_CANCELLED }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.history_resolve_cancelled))
            }
        }
        if (cancellable) {
            OutlinedButton(onClick = { dialog = DetailDialog.CANCEL }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.history_cancel))
            }
        }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.history_back))
        }
    }

    when (dialog) {
        DetailDialog.RETRY -> RetryDialog(
            ambiguous = ambiguous,
            acknowledged = acknowledged,
            onAcknowledged = { acknowledged = it },
            onConfirm = { dialog = null; onRetry(acknowledged) },
            onDismiss = { dialog = null },
        )
        DetailDialog.RESOLVE_FAILED, DetailDialog.RESOLVE_CANCELLED -> {
            val resolution = if (dialog == DetailDialog.RESOLVE_FAILED) AmbiguousResolution.MARK_FAILED else AmbiguousResolution.MARK_CANCELLED
            ConfirmationDialog(
                title = stringResource(R.string.history_resolve_confirm_title),
                message = stringResource(R.string.history_resolve_confirm_body),
                confirmLabel = stringResource(R.string.history_confirm),
                dismissLabel = stringResource(R.string.history_dismiss),
                onConfirm = { dialog = null; onResolve(resolution) },
                onDismiss = { dialog = null },
            )
        }
        DetailDialog.CANCEL -> ConfirmationDialog(
            title = stringResource(R.string.history_cancel_confirm_title),
            message = stringResource(R.string.history_cancel_confirm_body),
            confirmLabel = stringResource(R.string.history_confirm),
            dismissLabel = stringResource(R.string.history_dismiss),
            onConfirm = { dialog = null; onCancel() },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

private enum class DetailDialog { RETRY, RESOLVE_FAILED, RESOLVE_CANCELLED, CANCEL }

@Composable
private fun RetryDialog(
    ambiguous: Boolean,
    acknowledged: Boolean,
    onAcknowledged: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_retry_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.history_retry_confirm_body))
                if (ambiguous) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.toggleable(
                            value = acknowledged,
                            onValueChange = onAcknowledged,
                            role = Role.Checkbox,
                        ),
                    ) {
                        Checkbox(checked = acknowledged, onCheckedChange = null)
                        Text(stringResource(R.string.history_retry_duplicate), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm, enabled = !ambiguous || acknowledged) {
                Text(stringResource(R.string.history_retry_go))
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.history_dismiss)) }
        },
    )
}

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

private fun formatTime(item: HistoryItem): String =
    TIME_FORMAT.format(item.occurredAt.atZone(ZoneId.systemDefault()))

private fun statePresentation(state: DeliveryState): Pair<Int, StatusTone> = when (state) {
    DeliveryState.PENDING -> R.string.state_pending to StatusTone.NEUTRAL
    DeliveryState.SENDING -> R.string.state_sending to StatusTone.WARNING
    DeliveryState.RETRYING -> R.string.state_retrying to StatusTone.WARNING
    DeliveryState.SENT -> R.string.state_sent to StatusTone.POSITIVE
    DeliveryState.FAILED -> R.string.state_failed to StatusTone.ERROR
    DeliveryState.AMBIGUOUS -> R.string.state_ambiguous to StatusTone.WARNING
    DeliveryState.CANCELLED -> R.string.state_cancelled to StatusTone.NEUTRAL
    DeliveryState.EXPIRED -> R.string.state_expired to StatusTone.NEUTRAL
}

private fun historyMessage(message: HistoryMessage?): Int? = when (message) {
    HistoryMessage.RETRY_SCHEDULED -> R.string.history_msg_retry_scheduled
    HistoryMessage.RETRY_REFUSED -> R.string.history_msg_retry_refused
    HistoryMessage.RETRY_EXPIRED -> R.string.history_msg_retry_expired
    HistoryMessage.RESOLVED -> R.string.history_msg_resolved
    HistoryMessage.CANCELLED -> R.string.history_msg_cancelled
    HistoryMessage.CANCELLED_IN_FLIGHT -> R.string.history_msg_cancelled_in_flight
    HistoryMessage.CANCEL_REFUSED -> R.string.history_msg_cancel_refused
    HistoryMessage.CLEARED -> R.string.history_msg_cleared
    HistoryMessage.FAILED -> R.string.history_msg_failed
    null -> null
}
