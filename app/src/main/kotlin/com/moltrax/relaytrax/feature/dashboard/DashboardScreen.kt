package com.moltrax.relaytrax.feature.dashboard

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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.domain.MonitoringState
import com.moltrax.relaytrax.domain.policy.Readiness
import com.moltrax.relaytrax.domain.policy.ReadinessReason
import com.moltrax.relaytrax.ui.StatusChip
import com.moltrax.relaytrax.ui.StatusTone
import kotlinx.coroutines.launch

/** App-lock switch state. Hidden while locked so the lock cannot be turned off unauthenticated. */
data class LockCardState(
    val visible: Boolean,
    val enabled: Boolean,
    val messageRes: Int? = null,
)

@Composable
fun DashboardRoute(
    viewModel: DashboardViewModel,
    lockCard: LockCardState,
    onToggleLock: (Boolean) -> Unit,
    onOpenConsent: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTelegram: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    onOpenCalls: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    stats: LocalStats = LocalStats.EMPTY,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    DashboardContent(
        state = state,
        lockCard = lockCard,
        onStart = { scope.launch { viewModel.requestStart() } },
        onStop = { scope.launch { viewModel.stop() } },
        onToggleLock = onToggleLock,
        onOpenConsent = onOpenConsent,
        onOpenDiagnostics = onOpenDiagnostics,
        onOpenTelegram = onOpenTelegram,
        onOpenRules = onOpenRules,
        onOpenCalls = onOpenCalls,
        onOpenHistory = onOpenHistory,
        onOpenSettings = onOpenSettings,
        stats = stats,
        modifier = modifier,
    )
}

@Composable
fun DashboardContent(
    state: DashboardState,
    lockCard: LockCardState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleLock: (Boolean) -> Unit,
    onOpenConsent: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTelegram: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    onOpenCalls: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    stats: LocalStats = LocalStats.EMPTY,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(R.string.dashboard_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )

        val (statusLabel, tone) = statusPresentation(state.status.state)
        StatusChip(label = stringResource(statusLabel), tone = tone)
        if (state.status.state == MonitoringState.INACTIVE || state.status.state == MonitoringState.BLOCKED) {
            Text(stringResource(R.string.dashboard_inactive_body))
        }

        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_start))
        }
        // Stop is deliberately unconditional: no lock, readiness or onboarding state disables it.
        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_stop))
        }

        messageResource(state.message)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }

        val readiness = state.readiness
        if (readiness is Readiness.Blocked) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.section_missing),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    readiness.reasons.forEach { Text("• " + stringResource(reasonResource(it))) }
                }
            }
        }

        if (lockCard.visible) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.lock_card_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.lock_card_body), style = MaterialTheme.typography.bodySmall)
                        lockCard.messageRes?.let {
                            Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Switch(checked = lockCard.enabled, onCheckedChange = onToggleLock)
                }
            }
        }

        OutlinedButton(onClick = onOpenConsent, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_consent))
        }
        StatsLine(stats)
        OutlinedButton(onClick = onOpenHistory, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_history))
        }
        OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_settings))
        }
        OutlinedButton(onClick = onOpenCalls, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_calls))
        }
        OutlinedButton(onClick = onOpenRules, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_rules))
        }
        OutlinedButton(onClick = onOpenTelegram, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_telegram))
        }
        OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_open_diagnostics))
        }
    }
}

private fun statusPresentation(state: MonitoringState): Pair<Int, StatusTone> = when (state) {
    MonitoringState.INACTIVE -> R.string.monitoring_inactive to StatusTone.NEUTRAL
    MonitoringState.STARTING -> R.string.monitoring_starting to StatusTone.WARNING
    MonitoringState.ACTIVE -> R.string.monitoring_active to StatusTone.POSITIVE
    MonitoringState.DEGRADED -> R.string.monitoring_degraded to StatusTone.WARNING
    MonitoringState.STOPPING -> R.string.monitoring_stopping to StatusTone.WARNING
    MonitoringState.BLOCKED -> R.string.monitoring_blocked to StatusTone.ERROR
}

private fun messageResource(message: DashboardMessage?): Int? = when (message) {
    DashboardMessage.NOT_READY -> R.string.message_not_ready
    DashboardMessage.LOCKED -> R.string.message_locked
    DashboardMessage.UNAVAILABLE -> R.string.message_unavailable
    DashboardMessage.START_FAILED -> R.string.message_start_failed
    DashboardMessage.STARTED -> R.string.message_started
    DashboardMessage.STOPPED -> R.string.message_stopped
    DashboardMessage.STOP_FAILED -> R.string.message_stop_failed
    null -> null
}

private fun reasonResource(reason: ReadinessReason): Int = when (reason) {
    ReadinessReason.ONBOARDING_INCOMPLETE -> R.string.reason_onboarding_incomplete
    ReadinessReason.CONSENT_MISSING -> R.string.reason_consent_missing
    ReadinessReason.POLICY_OUTDATED -> R.string.reason_policy_outdated
    ReadinessReason.PERMISSION_MISSING -> R.string.reason_permission_missing
    ReadinessReason.PERMISSION_UNSUPPORTED -> R.string.reason_permission_unsupported
    ReadinessReason.RECIPIENT_MISSING -> R.string.reason_recipient_missing
    ReadinessReason.TOKEN_MISSING -> R.string.reason_token_missing
    ReadinessReason.NOTIFICATIONS_BLOCKED -> R.string.reason_notifications_blocked
    ReadinessReason.MONITORING_UNAVAILABLE -> R.string.reason_monitoring_unavailable
}

@Composable
private fun StatsLine(stats: LocalStats) {
    // Pending is never counted as sent; "needs review" is the ambiguous count on its own.
    val waiting = stats.pending + stats.sending + stats.retrying
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.history_stats_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.history_stat_sent, stats.sent))
            Text(stringResource(R.string.history_stat_waiting, waiting))
            Text(stringResource(R.string.history_stat_review, stats.ambiguous))
            Text(stringResource(R.string.history_stat_failed, stats.failed))
        }
    }
}
