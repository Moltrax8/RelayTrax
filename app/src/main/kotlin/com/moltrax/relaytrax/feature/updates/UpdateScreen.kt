package com.moltrax.relaytrax.feature.updates

import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.BuildConfig
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.UpdateBlockReason

@Composable
fun UpdateRoute(
    viewModel: UpdateViewModel,
    permissionSettings: () -> Intent,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.updates_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.updates_current, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        Text(stringResource(R.string.updates_intro))
        when (val ui = state) {
            UpdateUi.Unavailable -> Text(stringResource(R.string.updates_unavailable))
            UpdateUi.Idle -> CheckButton(viewModel)
            UpdateUi.Checking -> Text(stringResource(R.string.updates_checking))
            UpdateUi.UpToDate -> Done(R.string.updates_up_to_date, viewModel)
            is UpdateUi.Blocked -> Done(blockedText(ui.reason), viewModel)
            is UpdateUi.Available -> {
                Text(availableText(ui.candidate))
                Text(ui.candidate.manifest.changelog)
                Button(onClick = { viewModel.download(ui.candidate) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.updates_download))
                }
            }
            is UpdateUi.Downloading -> {
                Text(
                    stringResource(
                        R.string.updates_downloading,
                        Formatter.formatShortFileSize(context, ui.done),
                        Formatter.formatShortFileSize(context, ui.total),
                    ),
                )
                OutlinedButton(onClick = viewModel::cancelDownload, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.updates_cancel))
                }
            }
            is UpdateUi.Ready -> {
                Text(stringResource(R.string.updates_ready, ui.apk.manifest.versionName))
                Button(onClick = { viewModel.install(ui.apk) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.updates_install))
                }
            }
            is UpdateUi.NeedsInstallPermission -> {
                Text(stringResource(R.string.updates_needs_permission))
                Button(onClick = { context.startActivity(permissionSettings()) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.updates_open_settings))
                }
                OutlinedButton(onClick = { viewModel.install(ui.apk) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.updates_install))
                }
            }
            UpdateUi.InstallerOpened -> Text(stringResource(R.string.updates_installer_opened))
            UpdateUi.InstallCancelled -> Done(R.string.updates_install_cancelled, viewModel)
            is UpdateUi.Failed -> {
                Text(stringResource(R.string.updates_failed, ui.message))
                CheckButton(viewModel)
            }
        }
    }
}

@Composable
private fun CheckButton(viewModel: UpdateViewModel) {
    Button(onClick = viewModel::check, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.updates_check))
    }
}

@Composable
private fun Done(message: Int, viewModel: UpdateViewModel) {
    Text(stringResource(message))
    CheckButton(viewModel)
}

private fun blockedText(reason: UpdateBlockReason): Int = when (reason) {
    UpdateBlockReason.PACKAGE_MISMATCH -> R.string.updates_blocked_package
    UpdateBlockReason.NOT_NEWER -> R.string.updates_blocked_older
    UpdateBlockReason.MIN_SDK_TOO_HIGH -> R.string.updates_blocked_sdk
}

@Composable
private fun availableText(candidate: ReleaseCandidate): String {
    val size = Formatter.formatShortFileSize(LocalContext.current, candidate.manifest.sizeBytes)
    return stringResource(R.string.updates_available, candidate.versionName, size)
}
