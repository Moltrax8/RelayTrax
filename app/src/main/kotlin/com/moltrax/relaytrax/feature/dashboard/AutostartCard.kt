package com.moltrax.relaytrax.feature.dashboard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.moltrax.relaytrax.R

private const val PREFS = "relaytrax_ui"
private const val DISMISSED = "autostart_hint_dismissed"

internal fun isXiaomiFamily(): Boolean =
    Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

/**
 * Xiaomi phones stop an app from waking for an incoming SMS unless "Autostart" is on, and the system gives apps
 * no way to read that switch. So the card cannot know the state; it explains the step once and opens the screen.
 */
@Composable
fun AutostartCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var hidden by remember { mutableStateOf(!isXiaomiFamily() || isDismissed(context)) }
    if (hidden) return
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.autostart_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.autostart_body), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { openAutostart(context) }) { Text(stringResource(R.string.autostart_open)) }
                TextButton(onClick = { dismiss(context); hidden = true }) { Text(stringResource(R.string.autostart_done)) }
            }
        }
    }
}

private fun isDismissed(context: Context): Boolean = try {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DISMISSED, false)
} catch (ignored: RuntimeException) {
    false
}

private fun dismiss(context: Context) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DISMISSED, true).apply()
}

private fun openAutostart(context: Context) {
    val miui = Intent().setComponent(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(miui)
    } catch (ignored: Exception) {
        context.startActivity(fallback)
    }
}
