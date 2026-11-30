package com.moltrax.relaytrax.feature.onboarding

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PolicyVersions
import kotlinx.coroutines.launch

@Composable
fun OnboardingRoute(
    viewModel: OnboardingViewModel,
    onFinished: () -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    OnboardingContent(
        state = state,
        onAcceptDisclosure = { scope.launch { viewModel.acceptDisclosure(PolicyVersions.DISCLOSURE) } },
        onSaveLabel = { scope.launch { viewModel.setDeviceLabel(it) } },
        onSaveRegion = { scope.launch { viewModel.setPhoneRegion(it) } },
        onConsent = { feature, enabled -> scope.launch { viewModel.setFeatureConsent(feature, enabled) } },
        onReviewPermissions = onOpenPermissions,
        onFinish = {
            scope.launch {
                if (viewModel.completeOnboarding() is com.moltrax.relaytrax.domain.Outcome.Success) onFinished()
            }
        },
        modifier = modifier,
    )
}

@Composable
fun OnboardingContent(
    state: OnboardingState,
    onAcceptDisclosure: () -> Unit,
    onSaveLabel: (String) -> Unit,
    onSaveRegion: (String) -> Unit,
    onConsent: (Feature, Boolean) -> Unit,
    onReviewPermissions: () -> Unit,
    onFinish: () -> Unit,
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
            stringResource(R.string.onboarding_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.onboarding_intro), style = MaterialTheme.typography.bodyLarge)

        DisclosureCard(accepted = state.disclosureAccepted, onAccept = onAcceptDisclosure)

        DeviceLabelField(initial = state.deviceLabel, onSave = onSaveLabel)
        FieldMessage(state.message == OnboardingMessage.INVALID_LABEL, R.string.error_invalid_label)

        RegionField(initial = state.phoneRegion.orEmpty(), onSave = onSaveRegion)
        FieldMessage(state.message == OnboardingMessage.INVALID_REGION, R.string.error_invalid_region)

        ConsentCard(state = state, onConsent = onConsent)

        OutlinedButton(onClick = onReviewPermissions, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_review_permissions))
        }

        StateMessage(state.message)

        Button(onClick = onFinish, enabled = state.canComplete, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_finish_setup))
        }
        Text(stringResource(R.string.finish_note), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DisclosureCard(accepted: Boolean, onAccept: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.disclosure_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.disclosure_data))
            Text(stringResource(R.string.disclosure_destination))
            Text(stringResource(R.string.disclosure_local))
            if (accepted) {
                Text(
                    stringResource(R.string.disclosure_accepted),
                    style = MaterialTheme.typography.labelLarge,
                )
            } else {
                Button(onClick = onAccept) { Text(stringResource(R.string.disclosure_accept)) }
            }
        }
    }
}

@Composable
private fun DeviceLabelField(initial: String, onSave: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(R.string.label_device_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.label_device_name_hint), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { onSave(text) }) { Text(stringResource(R.string.action_save)) }
    }
}

@Composable
private fun RegionField(initial: String, onSave: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.take(2) },
            label = { Text(stringResource(R.string.label_phone_region)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { onSave(text) }) { Text(stringResource(R.string.action_save)) }
    }
}

@Composable
private fun ConsentCard(state: OnboardingState, onConsent: (Feature, Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.section_consent),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            ConsentRow(
                label = stringResource(R.string.consent_sms),
                checked = state.consents[Feature.SMS_NOTICE] == true,
                enabled = state.disclosureAccepted,
                onChange = { onConsent(Feature.SMS_NOTICE, it) },
            )
            ConsentRow(
                label = stringResource(R.string.consent_call),
                checked = state.consents[Feature.CALL_SUMMARY] == true,
                enabled = state.disclosureAccepted,
                onChange = { onConsent(Feature.CALL_SUMMARY, it) },
            )
            if (!state.disclosureAccepted) {
                Text(stringResource(R.string.consent_needs_disclosure), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.consent_not_permission), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ConsentRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun FieldMessage(visible: Boolean, message: Int) {
    if (visible) {
        Text(stringResource(message), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun StateMessage(message: OnboardingMessage?) {
    val resource = when (message) {
        OnboardingMessage.DISCLOSURE_REQUIRED -> R.string.error_disclosure_required
        OnboardingMessage.STALE_DISCLOSURE -> R.string.error_stale_disclosure
        OnboardingMessage.SAVE_FAILED -> R.string.error_save_failed
        OnboardingMessage.INVALID_LABEL, OnboardingMessage.INVALID_REGION, null -> null
    }
    if (resource != null) {
        Text(stringResource(resource), color = MaterialTheme.colorScheme.error)
    }
}
