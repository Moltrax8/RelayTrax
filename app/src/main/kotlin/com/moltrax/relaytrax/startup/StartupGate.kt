package com.moltrax.relaytrax.startup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.di.AppContainer
import com.moltrax.relaytrax.di.StartupState
import com.moltrax.relaytrax.domain.Outcome
import kotlinx.coroutines.launch

/**
 * Startup gate.
 *
 * A database that cannot be opened stays failed. The only recovery is the explicit local
 * reset below; the app never deletes user data automatically and never falls back to
 * plaintext storage.
 */
@Composable
fun StartupRoute(container: AppContainer) {
    val state by container.startup.collectAsStateWithLifecycle()

    LaunchedEffect(container) {
        container.start()
    }

    when (val current = state) {
        StartupState.Opening -> OpeningScreen()
        is StartupState.Failed -> StartupFailureScreen(
            safeMessage = current.failure.safeMessage,
            onReset = { container.resetAll() },
            onRestart = { container.start() },
        )
        is StartupState.Ready -> com.moltrax.relaytrax.navigation.RelayNavHost(container, current.repositories)
    }
}

@Composable
private fun OpeningScreen() {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.startup_opening),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun StartupFailureScreen(
    safeMessage: String,
    onReset: suspend () -> Outcome<Unit>,
    onRestart: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirmation by remember { mutableStateOf("") }
    var resetting by remember { mutableStateOf(false) }
    var resetFailure by remember { mutableStateOf<String?>(null) }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.startup_failed_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = safeMessage,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.startup_failed_body),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.startup_reset_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedTextField(
                value = confirmation,
                onValueChange = { value ->
                    confirmation = value.take(16)
                    resetFailure = null
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !resetting,
                singleLine = true,
                label = { Text(stringResource(R.string.startup_reset_confirm_label)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                ),
            )
            resetFailure?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(
                onClick = {
                    resetting = true
                    resetFailure = null
                    scope.launch {
                        when (val result = onReset()) {
                            is Outcome.Failure -> resetFailure = result.failure.safeMessage
                            is Outcome.Success -> {
                                confirmation = ""
                                onRestart()
                            }
                        }
                        resetting = false
                    }
                },
                enabled = !resetting && confirmation == RESET_CONFIRMATION,
            ) {
                Text(
                    text = stringResource(
                        if (resetting) R.string.startup_resetting else R.string.startup_reset_action,
                    ),
                )
            }
        }
    }
}

private const val RESET_CONFIRMATION = "RESET"
