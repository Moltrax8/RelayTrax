package com.moltrax.relaytrax.feature.updates

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.UpdateDecision
import com.moltrax.relaytrax.update.UpdateCoordinator

/**
 * Asks once per launch whether a newer stable release exists (at most every fifteen minutes, see
 * [UpdateCoordinator.checkOnLaunch]) and shows what changed. It never downloads: "Update now" only opens the
 * update screen, where the user still taps Download and then confirms in Android's installer. Failures are silent;
 * the manual check on the update screen reports them.
 */
@Composable
fun UpdatePrompt(coordinator: UpdateCoordinator?, onUpdateNow: () -> Unit) {
    var candidate by remember { mutableStateOf<ReleaseCandidate?>(null) }
    LaunchedEffect(coordinator) {
        val updater = coordinator ?: return@LaunchedEffect
        val result = updater.checkOnLaunch()
        if (result is Outcome.Success && result.value is UpdateDecision.Available) {
            candidate = (result.value as UpdateDecision.Available).candidate
        }
    }
    val found = candidate ?: return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { candidate = null },
        title = { Text(stringResource(R.string.update_prompt_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(
                        R.string.update_prompt_version,
                        found.manifest.versionName,
                        Formatter.formatShortFileSize(context, found.manifest.sizeBytes),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.update_prompt_whats_new),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(bullets(found.manifest.changelog), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = { candidate = null; onUpdateNow() }) { Text(stringResource(R.string.update_prompt_now)) }
        },
        dismissButton = {
            TextButton(onClick = { candidate = null }) { Text(stringResource(R.string.update_prompt_later)) }
        },
    )
}

/** Release notes are plain lines; lines starting with "-" become bullets and headings stay as they are. */
internal fun bullets(changelog: String): String = changelog.lines()
    .map { it.trimEnd() }
    .filter { it.isNotBlank() }
    .joinToString("\n") { line -> if (line.startsWith("- ")) "•  " + line.removePrefix("- ") else line }
