package com.moltrax.relaytrax.platform

import android.Manifest
import android.os.Build
import com.moltrax.relaytrax.domain.PermissionKind

/**
 * Maps domain permission kinds to Android manifest permissions.
 *
 * Returns `null` when the permission is not a runtime permission in P00 or is introduced by
 * a later phase. Callers must not request a null mapping.
 */
object AndroidPermissions {

    fun manifestPermission(kind: PermissionKind): String? = when (kind) {
        PermissionKind.RECEIVE_SMS -> Manifest.permission.RECEIVE_SMS
        PermissionKind.READ_CALL_LOG -> Manifest.permission.READ_CALL_LOG
        PermissionKind.READ_PHONE_STATE -> Manifest.permission.READ_PHONE_STATE
        PermissionKind.READ_CONTACTS -> Manifest.permission.READ_CONTACTS
        PermissionKind.POST_NOTIFICATIONS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.POST_NOTIFICATIONS
            } else {
                null
            }

        PermissionKind.INSTALL_PACKAGES,
        PermissionKind.BIOMETRIC,
        -> null
    }
}
