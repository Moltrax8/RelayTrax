package com.moltrax.relaytrax.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.PermissionKind
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.PermissionProbe

/**
 * Standard-API capability probe.
 *
 * No hidden APIs, no communication reads, no device identifiers. Notification readiness is
 * false when the runtime permission, app-level notification toggle or the diagnostics
 * channel is unavailable.
 */
class AndroidPermissionProbe(
    context: Context,
    private val clock: Clock,
    private val notificationChannelId: String,
) : PermissionProbe {

    private val appContext: Context = context.applicationContext

    override fun snapshot(): CapabilitySnapshot {
        val permissions = buildMap {
            put(PermissionKind.RECEIVE_SMS, runtimeStatus(Manifest.permission.RECEIVE_SMS))
            put(PermissionKind.READ_CALL_LOG, runtimeStatus(Manifest.permission.READ_CALL_LOG))
            put(PermissionKind.READ_PHONE_STATE, runtimeStatus(Manifest.permission.READ_PHONE_STATE))
            put(PermissionKind.READ_CONTACTS, runtimeStatus(Manifest.permission.READ_CONTACTS))
            put(PermissionKind.POST_NOTIFICATIONS, notificationPermissionStatus())
        }

        return CapabilitySnapshot(
            permissions = permissions,
            notificationReady = notificationReady(),
            capturedAt = clock.now(),
        )
    }

    private fun runtimeStatus(permission: String): CapabilityStatus =
        if (ContextCompat.checkSelfPermission(appContext, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            CapabilityStatus.READY
        } else {
            CapabilityStatus.DENIED
        }

    private fun notificationPermissionStatus(): CapabilityStatus =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            // POST_NOTIFICATIONS does not exist before API 33.
            CapabilityStatus.READY
        } else {
            runtimeStatus(Manifest.permission.POST_NOTIFICATIONS)
        }

    private fun notificationReady(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        val manager = NotificationManagerCompat.from(appContext)
        if (!manager.areNotificationsEnabled()) return false

        val channel = manager.getNotificationChannel(notificationChannelId) ?: return false
        return channel.importance != android.app.NotificationManager.IMPORTANCE_NONE
    }
}
