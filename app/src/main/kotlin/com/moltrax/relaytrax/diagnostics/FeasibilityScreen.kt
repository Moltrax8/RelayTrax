package com.moltrax.relaytrax.diagnostics

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moltrax.relaytrax.R
import com.moltrax.relaytrax.SystemClock
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.DeviceInfo
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.platform.AndroidDeviceInfoProvider
import com.moltrax.relaytrax.platform.AndroidPermissionProbe
import com.moltrax.relaytrax.platform.AndroidPermissions

private val p00Permissions = listOf(
    PermissionKind.RECEIVE_SMS,
    PermissionKind.READ_CALL_LOG,
    PermissionKind.READ_PHONE_STATE,
    PermissionKind.READ_CONTACTS,
    PermissionKind.POST_NOTIFICATIONS,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeasibilityRoute() {
    val context = LocalContext.current
    val viewModel: FeasibilityViewModel = viewModel {
        FeasibilityViewModel(
            permissionProbe = AndroidPermissionProbe(
                context = context.applicationContext,
                clock = SystemClock,
                notificationChannelId = FeasibilityNotifications.CHANNEL_ID,
            ),
            deviceInfoProvider = AndroidDeviceInfoProvider(),
        )
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.onPermissionResult()
    }

    LaunchedEffect(viewModel) {
        viewModel.permissionRequests.collect { request ->
            val permissions = request.permissions
                .mapNotNull(AndroidPermissions::manifestPermission)
                .distinct()
            if (permissions.isEmpty()) {
                viewModel.onPermissionResult()
            } else {
                permissionLauncher.launch(permissions.toTypedArray())
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }

    var notificationFeedback by remember { mutableStateOf<Int?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feasibility_title)) },
                actions = {
                    TextButton(onClick = viewModel::refresh) {
                        Text(stringResource(R.string.action_refresh))
                    }
                },
            )
        },
    ) { innerPadding ->
        FeasibilityContent(
            state = state,
            notificationFeedback = notificationFeedback,
            onRequestFeature = { feature -> viewModel.onRequestPermission(feature) },
            onRequestPermission = { kind -> viewModel.onRequestPermission(kind) },
            onTestNotification = {
                val posted = FeasibilityNotifications.showTestNotification(context)
                notificationFeedback = if (posted) {
                    R.string.notification_test_posted
                } else {
                    R.string.notification_test_blocked
                }
                viewModel.refresh()
            },
            onOpenNotificationSettings = {
                context.startActivity(FeasibilityNotifications.notificationSettingsIntent(context))
            },
            onOpenAppSettings = {
                context.startActivity(FeasibilityNotifications.appSettingsIntent(context))
            },
            modifier = Modifier.padding(innerPadding),
        )
    }
}

@Composable
private fun FeasibilityContent(
    state: FeasibilityUiState,
    notificationFeedback: Int?,
    onRequestFeature: (Feature) -> Unit,
    onRequestPermission: (PermissionKind) -> Unit,
    onTestNotification: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DeviceCard(state.deviceInfo)

        SectionCard(stringResource(R.string.section_features)) {
            FeatureRow(
                label = stringResource(R.string.feature_sms_notice),
                result = state.smsCapability,
                onRequest = { onRequestFeature(Feature.SMS_NOTICE) },
            )
            HorizontalDivider()
            FeatureRow(
                label = stringResource(R.string.feature_call_summary),
                result = state.callCapability,
                onRequest = { onRequestFeature(Feature.CALL_SUMMARY) },
            )
        }

        SectionCard(stringResource(R.string.section_permissions)) {
            p00Permissions.forEachIndexed { index, kind ->
                val status = state.capability?.permissions?.get(kind) ?: CapabilityStatus.UNKNOWN
                PermissionRow(
                    label = permissionLabel(kind),
                    status = status,
                    optional = kind == PermissionKind.READ_CONTACTS,
                    onRequest = if (AndroidPermissions.manifestPermission(kind) != null) {
                        { onRequestPermission(kind) }
                    } else {
                        null
                    },
                )
                if (index != p00Permissions.lastIndex) {
                    HorizontalDivider()
                }
            }
            TextButton(onClick = onOpenAppSettings) {
                Text(stringResource(R.string.action_app_settings))
            }
        }

        SectionCard(stringResource(R.string.section_notifications)) {
            Text(
                text = stringResource(
                    if (state.notificationReady) {
                        R.string.notification_ready
                    } else {
                        R.string.notification_blocked
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onTestNotification) {
                    Text(stringResource(R.string.action_test_notification))
                }
                TextButton(onClick = onOpenNotificationSettings) {
                    Text(stringResource(R.string.action_notification_settings))
                }
            }
            notificationFeedback?.let { message ->
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            text = stringResource(R.string.diagnostics_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DeviceCard(deviceInfo: DeviceInfo?) {
    SectionCard(stringResource(R.string.section_device)) {
        if (deviceInfo == null) {
            Text(stringResource(R.string.status_unknown))
            return@SectionCard
        }

        InfoRow(R.string.label_api_level, deviceInfo.apiLevel.toString())
        InfoRow(R.string.label_manufacturer, deviceInfo.manufacturer)
        InfoRow(R.string.label_model, deviceInfo.model)
        InfoRow(R.string.label_os_build, deviceInfo.osBuild)
        InfoRow(
            R.string.label_miui,
            deviceInfo.miuiLabel ?: stringResource(R.string.value_not_exposed),
        )
    }
}

@Composable
private fun InfoRow(label: Int, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(label),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            modifier = Modifier.weight(1.6f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun FeatureRow(
    label: String,
    result: CapabilityResult,
    onRequest: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        ResultBadge(result)
        if (result == CapabilityResult.Denied || result == CapabilityResult.Unknown) {
            TextButton(onClick = onRequest) {
                Text(stringResource(R.string.action_request))
            }
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    status: CapabilityStatus,
    optional: Boolean,
    onRequest: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            if (optional) {
                Text(
                    text = stringResource(R.string.permission_optional),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        StatusBadge(status)
        val requestable = status == CapabilityStatus.DENIED || status == CapabilityStatus.UNKNOWN
        if (requestable && onRequest != null) {
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onRequest) {
                Text(stringResource(R.string.action_request))
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ResultBadge(result: CapabilityResult) {
    val status = when (result) {
        CapabilityResult.Ready -> CapabilityStatus.READY
        CapabilityResult.Denied -> CapabilityStatus.DENIED
        CapabilityResult.Unsupported -> CapabilityStatus.UNSUPPORTED
        CapabilityResult.Unknown -> CapabilityStatus.UNKNOWN
    }
    StatusBadge(status)
}

@Composable
private fun StatusBadge(status: CapabilityStatus) {
    val label = when (status) {
        CapabilityStatus.READY -> R.string.status_ready
        CapabilityStatus.DENIED -> R.string.status_denied
        CapabilityStatus.UNSUPPORTED -> R.string.status_unsupported
        CapabilityStatus.UNKNOWN -> R.string.status_unknown
    }
    val color = when (status) {
        CapabilityStatus.READY -> MaterialTheme.colorScheme.primary
        CapabilityStatus.DENIED -> MaterialTheme.colorScheme.error
        CapabilityStatus.UNSUPPORTED -> MaterialTheme.colorScheme.tertiary
        CapabilityStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = color.copy(alpha = 0.12f),
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = stringResource(label),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}

@Composable
private fun permissionLabel(kind: PermissionKind): String = when (kind) {
    PermissionKind.RECEIVE_SMS -> stringResource(R.string.permission_receive_sms)
    PermissionKind.READ_CALL_LOG -> stringResource(R.string.permission_read_call_log)
    PermissionKind.READ_PHONE_STATE -> stringResource(R.string.permission_read_phone_state)
    PermissionKind.READ_CONTACTS -> stringResource(R.string.permission_read_contacts)
    PermissionKind.POST_NOTIFICATIONS -> stringResource(R.string.permission_post_notifications)
    PermissionKind.INSTALL_PACKAGES,
    PermissionKind.BIOMETRIC,
    -> kind.name
}
