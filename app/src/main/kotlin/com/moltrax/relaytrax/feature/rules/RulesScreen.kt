package com.moltrax.relaytrax.feature.rules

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderKindHint
import kotlinx.coroutines.launch

@Composable
fun RulesRoute(viewModel: RulesViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf("") }
    var previewLabel by remember { mutableStateOf("") }

    LaunchedEffect(state.includeSim, previewLabel) { preview = viewModel.previewText(previewLabel) }

    RulesContent(
        state = state,
        preview = preview,
        onSave = { form, done -> scope.launch { if (viewModel.save(form) is Outcome.Success) done() } },
        onToggle = { id, enabled -> scope.launch { viewModel.setEnabled(id, enabled) } },
        onDelete = { id -> scope.launch { viewModel.delete(id) } },
        onIncludeSim = { scope.launch { viewModel.setIncludeSim(it) } },
        onLabelChanged = { previewLabel = it },
        modifier = modifier,
    )
}

@Composable
fun RulesContent(
    state: RulesState,
    preview: String,
    onSave: (RuleForm, () -> Unit) -> Unit,
    onToggle: (RuleId, Boolean) -> Unit,
    onDelete: (RuleId) -> Unit,
    onIncludeSim: (Boolean) -> Unit,
    onLabelChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<RuleForm?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.rules_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.rules_intro))

        if (state.rules.isEmpty()) Text(stringResource(R.string.rules_empty))
        state.rules.forEach { rule ->
            RuleCard(
                rule = rule,
                onToggle = { onToggle(rule.id, it) },
                onEdit = {
                    editing = RuleForm(
                        id = rule.id,
                        sender = rule.sender,
                        kind = SenderKindHint.AUTO,
                        label = rule.label,
                        simScope = rule.simScope,
                        enabled = rule.enabled,
                    )
                    onLabelChanged(rule.label)
                },
                onDelete = { onDelete(rule.id) },
            )
        }

        val form = editing
        if (form == null) {
            Button(onClick = { editing = RuleForm() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.rules_add))
            }
        } else {
            RuleEditor(
                initial = form,
                error = state.error,
                onSave = { onSave(it) { editing = null } },
                onCancel = { editing = null },
                onLabelChanged = onLabelChanged,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.rules_include_sim), modifier = Modifier.weight(1f))
            Switch(checked = state.includeSim, onCheckedChange = onIncludeSim)
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.rules_preview_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(preview)
                Text(stringResource(R.string.rules_preview_note), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun RuleCard(rule: RuleItem, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(rule.label, style = MaterialTheme.typography.titleMedium)
            Text(rule.sender)
            Text(
                if (rule.simScope == "*") stringResource(R.string.rules_scope_any)
                else stringResource(R.string.rules_scope_sim, rule.simScope),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
                Text(stringResource(R.string.rules_enabled), modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onEdit) { Text(stringResource(R.string.rules_edit)) }
                OutlinedButton(onClick = onDelete) { Text(stringResource(R.string.rules_delete)) }
            }
        }
    }
}

@Composable
private fun RuleEditor(
    initial: RuleForm,
    error: RuleError?,
    onSave: (RuleForm) -> Unit,
    onCancel: () -> Unit,
    onLabelChanged: (String) -> Unit,
) {
    var form by remember(initial) { mutableStateOf(initial) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = form.sender,
                onValueChange = { form = form.copy(sender = it) },
                label = { Text(stringResource(R.string.rules_editor_sender)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KindChip(form.kind, SenderKindHint.AUTO, R.string.rules_kind_auto) { form = form.copy(kind = it) }
                KindChip(form.kind, SenderKindHint.PHONE, R.string.rules_kind_phone) { form = form.copy(kind = it) }
                KindChip(form.kind, SenderKindHint.SHORT_CODE, R.string.rules_kind_short) { form = form.copy(kind = it) }
            }
            OutlinedTextField(
                value = form.label,
                onValueChange = { form = form.copy(label = it); onLabelChanged(it) },
                label = { Text(stringResource(R.string.rules_editor_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = form.simScope,
                onValueChange = { form = form.copy(simScope = it) },
                label = { Text(stringResource(R.string.rules_editor_scope)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            errorResource(error)?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(form) }) { Text(stringResource(R.string.rules_save)) }
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.rules_cancel)) }
            }
        }
    }
}

@Composable
private fun KindChip(current: SenderKindHint, value: SenderKindHint, label: Int, onSelect: (SenderKindHint) -> Unit) {
    FilterChip(selected = current == value, onClick = { onSelect(value) }, label = { Text(stringResource(label)) })
}

private fun errorResource(error: RuleError?): Int? = when (error) {
    RuleError.INVALID_SENDER -> R.string.rules_error_sender
    RuleError.AMBIGUOUS_KIND -> R.string.rules_error_kind
    RuleError.AMBIGUOUS_REGION -> R.string.rules_error_region
    RuleError.INVALID_LABEL -> R.string.rules_error_label
    RuleError.INVALID_SIM_SCOPE -> R.string.rules_error_scope
    RuleError.DUPLICATE -> R.string.rules_error_duplicate
    RuleError.LIMIT -> R.string.rules_error_limit
    RuleError.NOT_FOUND -> R.string.rules_error_missing
    RuleError.SAVE_FAILED -> R.string.rules_error_save
    null -> null
}
