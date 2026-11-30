package com.moltrax.relaytrax.feature.calls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.CapabilityResult
import kotlinx.coroutines.launch

@Composable
fun CallSettingsRoute(
    viewModel: CallSettingsViewModel,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf("") }
    LaunchedEffect(state.fields) { preview = viewModel.previewText() }

    CallSettingsContent(
        state = state,
        preview = preview,
        onCategory = { kind, enabled -> scope.launch { viewModel.setCategory(kind, enabled) } },
        onField = { field, enabled -> scope.launch { viewModel.setField(field, enabled) } },
        onOpenPermissions = onOpenPermissions,
        modifier = modifier,
    )
}

@Composable
fun CallSettingsContent(
    state: CallSettingsState,
    preview: String,
    onCategory: (CallKind, Boolean) -> Unit,
    onField: (CallField, Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val available = state.capability == CapabilityResult.Ready
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.calls_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.calls_intro))

        if (!available) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.calls_unavailable))
                    OutlinedButton(onClick = onOpenPermissions) { Text(stringResource(R.string.calls_open_permissions)) }
                }
            }
        }
        messageResource(state.message)?.let { Text(stringResource(it)) }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.calls_categories),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(R.string.calls_categories_note), style = MaterialTheme.typography.bodySmall)
                CallKind.entries.forEach { kind ->
                    val on = kind in state.categories
                    ToggleRow(
                        label = stringResource(kindLabel(kind)),
                        checked = on,
                        enabled = available || on,
                        onChange = { onCategory(kind, it) },
                    )
                }
                Text(stringResource(R.string.calls_unsupported_note), style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.calls_fields),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                CallField.entries.forEach { field ->
                    ToggleRow(
                        label = stringResource(fieldLabel(field)),
                        checked = field in state.fields,
                        enabled = field != CallField.CATEGORY,
                        onChange = { onField(field, it) },
                    )
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.calls_preview_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(preview)
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

private fun kindLabel(kind: CallKind): Int = when (kind) {
    CallKind.INCOMING -> R.string.calls_kind_incoming
    CallKind.OUTGOING -> R.string.calls_kind_outgoing
    CallKind.MISSED -> R.string.calls_kind_missed
    CallKind.REJECTED -> R.string.calls_kind_rejected
    CallKind.BLOCKED -> R.string.calls_kind_blocked
}

private fun fieldLabel(field: CallField): Int = when (field) {
    CallField.CATEGORY -> R.string.calls_field_category
    CallField.DURATION -> R.string.calls_field_duration
    CallField.CONTACT -> R.string.calls_field_contact
    CallField.NUMBER -> R.string.calls_field_number
    CallField.SIM -> R.string.calls_field_sim
}

private fun messageResource(message: CallSettingsMessage?): Int? = when (message) {
    CallSettingsMessage.UNAVAILABLE -> R.string.calls_msg_unavailable
    CallSettingsMessage.SAVED -> R.string.calls_msg_saved
    CallSettingsMessage.FAILED -> R.string.calls_msg_failed
    null -> null
}
