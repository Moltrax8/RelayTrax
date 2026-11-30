package com.moltrax.relaytrax.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.LockMethod
import com.moltrax.relaytrax.domain.LockTimeout
import com.moltrax.relaytrax.domain.Settings
import com.moltrax.relaytrax.domain.ThemeMode
import kotlinx.coroutines.launch

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onOpenConsent: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val current = state.settings ?: return
    SettingsContent(
        settings = current,
        message = state.message,
        onTheme = { scope.launch { viewModel.setTheme(it) } },
        onDeviceLabel = { scope.launch { viewModel.setDeviceLabel(it) } },
        onPhoneRegion = { scope.launch { viewModel.setPhoneRegion(it) } },
        onRetention = { scope.launch { viewModel.setRetention(it) } },
        onAutostart = { scope.launch { viewModel.setAutostart(it) } },
        onAppLock = { enabled, method -> scope.launch { viewModel.setAppLock(enabled, method) } },
        onLockTimeout = { scope.launch { viewModel.setLockTimeout(it) } },
        onOpenConsent = onOpenConsent,
        onOpenDiagnostics = onOpenDiagnostics,
        modifier = modifier,
    )
}

@Composable
fun SettingsContent(
    settings: Settings,
    message: SettingsMessage?,
    onTheme: (ThemeMode) -> Unit,
    onDeviceLabel: (String) -> Unit,
    onPhoneRegion: (String) -> Unit,
    onRetention: (Int) -> Unit,
    onAutostart: (Boolean) -> Unit,
    onAppLock: (Boolean, LockMethod?) -> Unit,
    onLockTimeout: (LockTimeout) -> Unit,
    onOpenConsent: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var lockMethod by remember(settings.appLockMethod) { mutableStateOf(settings.appLockMethod ?: LockMethod.BIOMETRIC) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        messageResource(message)?.let { Text(stringResource(it)) }

        Section(R.string.settings_appearance) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(settings.theme == ThemeMode.SYSTEM, R.string.settings_theme_system) { onTheme(ThemeMode.SYSTEM) }
                Choice(settings.theme == ThemeMode.LIGHT, R.string.settings_theme_light) { onTheme(ThemeMode.LIGHT) }
                Choice(settings.theme == ThemeMode.DARK, R.string.settings_theme_dark) { onTheme(ThemeMode.DARK) }
            }
        }

        Section(R.string.settings_device) {
            SaveField(R.string.settings_device_label, settings.deviceLabel, onDeviceLabel)
            SaveField(R.string.settings_phone_region, settings.phoneRegion.orEmpty(), onPhoneRegion)
            Text(stringResource(R.string.settings_region_note), style = MaterialTheme.typography.bodySmall)
        }

        Section(R.string.settings_retention) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Limits.RETENTION_DAYS_ALLOWED.sorted().forEach { days ->
                    FilterChip(
                        selected = settings.retentionDays == days,
                        onClick = { onRetention(days) },
                        label = { Text(pluralStringResource(R.plurals.settings_retention_days, days, days)) },
                    )
                }
            }
            Text(stringResource(R.string.settings_retention_note), style = MaterialTheme.typography.bodySmall)
        }

        Section(R.string.settings_autostart) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.settings_autostart_note), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Switch(checked = settings.autostart, onCheckedChange = onAutostart)
            }
        }

        Section(R.string.settings_lock) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.settings_lock_switch), modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.appLockEnabled,
                    onCheckedChange = { enabled -> onAppLock(enabled, if (enabled) lockMethod else null) },
                )
            }
            if (!settings.appLockEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice(lockMethod == LockMethod.BIOMETRIC, R.string.settings_lock_method_biometric) { lockMethod = LockMethod.BIOMETRIC }
                    Choice(lockMethod == LockMethod.DEVICE_CREDENTIAL, R.string.settings_lock_method_credential) { lockMethod = LockMethod.DEVICE_CREDENTIAL }
                }
            }
            Text(stringResource(R.string.settings_lock_timeout), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(settings.lockTimeout == LockTimeout.IMMEDIATE, R.string.settings_timeout_now) { onLockTimeout(LockTimeout.IMMEDIATE) }
                Choice(settings.lockTimeout == LockTimeout.THIRTY_SECONDS, R.string.settings_timeout_30s) { onLockTimeout(LockTimeout.THIRTY_SECONDS) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(settings.lockTimeout == LockTimeout.ONE_MINUTE, R.string.settings_timeout_1m) { onLockTimeout(LockTimeout.ONE_MINUTE) }
                Choice(settings.lockTimeout == LockTimeout.FIVE_MINUTES, R.string.settings_timeout_5m) { onLockTimeout(LockTimeout.FIVE_MINUTES) }
            }
        }

        Section(R.string.settings_more) {
            OutlinedButton(onClick = onOpenConsent, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_consent))
            }
            OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_diagnostics))
            }
            OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_updates))
            }
            Text(stringResource(R.string.settings_updates_unavailable), style = MaterialTheme.typography.bodySmall)
        }

        Section(R.string.settings_privacy_title) {
            Text(stringResource(R.string.settings_privacy_body))
        }
    }
}

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
private fun Choice(selected: Boolean, label: Int, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(stringResource(label)) })
}

@Composable
private fun SaveField(label: Int, initial: String, onSave: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(label)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { onSave(text) }) { Text(stringResource(R.string.settings_save)) }
    }
}

private fun messageResource(message: SettingsMessage?): Int? = when (message) {
    SettingsMessage.SAVED -> R.string.settings_msg_saved
    SettingsMessage.INVALID_LABEL -> R.string.settings_msg_invalid_label
    SettingsMessage.INVALID_REGION -> R.string.settings_msg_invalid_region
    SettingsMessage.LOCK_UNAVAILABLE -> R.string.settings_msg_lock_unavailable
    SettingsMessage.FAILED -> R.string.settings_msg_failed
    null -> null
}
