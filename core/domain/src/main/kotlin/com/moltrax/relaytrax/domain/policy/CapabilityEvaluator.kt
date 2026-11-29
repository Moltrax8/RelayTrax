package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.PermissionKind

/**
 * Pure feature readiness evaluation.
 *
 * Required permissions:
 * - [Feature.SMS_NOTICE] requires [PermissionKind.RECEIVE_SMS].
 * - [Feature.CALL_SUMMARY] requires [PermissionKind.READ_CALL_LOG] and
 *   [PermissionKind.READ_PHONE_STATE].
 *
 * [PermissionKind.READ_CONTACTS] is optional and never gates a feature.
 * [PermissionKind.POST_NOTIFICATIONS] is reported through
 * [CapabilitySnapshot.notificationReady] because it gates monitoring visibility, not
 * collection.
 */
object CapabilityEvaluator {

    fun requiredFor(feature: Feature): Set<PermissionKind> = when (feature) {
        Feature.SMS_NOTICE -> setOf(PermissionKind.RECEIVE_SMS)
        Feature.CALL_SUMMARY -> setOf(
            PermissionKind.READ_CALL_LOG,
            PermissionKind.READ_PHONE_STATE,
        )
    }

    /**
     * Evaluates [feature] against [snapshot].
     *
     * Precedence is `UNSUPPORTED > DENIED > UNKNOWN > READY`. A missing required entry is
     * treated as [CapabilityStatus.UNKNOWN]. An empty required set is [CapabilityResult.Unknown]
     * rather than an implicit ready.
     */
    fun evaluate(snapshot: CapabilitySnapshot, feature: Feature): CapabilityResult {
        val required = requiredFor(feature)
        if (required.isEmpty()) return CapabilityResult.Unknown

        val statuses = required.map { kind ->
            snapshot.permissions[kind] ?: CapabilityStatus.UNKNOWN
        }

        return when {
            CapabilityStatus.UNSUPPORTED in statuses -> CapabilityResult.Unsupported
            CapabilityStatus.DENIED in statuses -> CapabilityResult.Denied
            CapabilityStatus.UNKNOWN in statuses -> CapabilityResult.Unknown
            else -> CapabilityResult.Ready
        }
    }
}
