package com.moltrax.relaytrax.feature.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.LocalStats
import com.moltrax.relaytrax.ui.StatusChip
import com.moltrax.relaytrax.ui.StatusTone

/** The one place that says whether monitoring is on, with the primary actions right under it. */
@Composable
fun HeroCard(
    statusLabel: Int,
    tone: StatusTone,
    showInactiveBody: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            StatusChip(label = stringResource(statusLabel), tone = tone)
            if (showInactiveBody) {
                Text(
                    stringResource(R.string.dashboard_inactive_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onStart, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_start)) }
                // Stop is deliberately unconditional: no lock, readiness or onboarding state disables it.
                FilledTonalButton(onClick = onStop, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_stop))
                }
            }
        }
    }
}

/** Four counters on one card. Pending is never counted as sent; "needs review" stays its own number. */
@Composable
fun StatsCard(stats: LocalStats, modifier: Modifier = Modifier) {
    val waiting = stats.pending + stats.sending + stats.retrying
    Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.history_stats_title), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(stringResource(R.string.history_stat_sent, stats.sent), Modifier.weight(1f))
                Stat(stringResource(R.string.history_stat_waiting, waiting), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(stringResource(R.string.history_stat_review, stats.ambiguous), Modifier.weight(1f))
                Stat(stringResource(R.string.history_stat_failed, stats.failed), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Stat(text: String, modifier: Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/** One grouped list of destinations instead of a stack of identical full-width buttons. */
@Composable
fun NavGroup(entries: List<Pair<Int, () -> Unit>>, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column {
            entries.forEachIndexed { index, (label, action) ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = action)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
