package com.moltrax.relaytrax.domain

/**
 * Platform permissions tracked by the capability snapshot.
 *
 * P00 declares and probes only the permissions it exercises. Later phases add the
 * permissions for their own features without changing this enum's ordering contract.
 */
enum class PermissionKind {
    RECEIVE_SMS,
    READ_CALL_LOG,
    READ_PHONE_STATE,
    READ_CONTACTS,
    POST_NOTIFICATIONS,
    INSTALL_PACKAGES,
    BIOMETRIC,
}
