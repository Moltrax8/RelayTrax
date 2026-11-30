package com.moltrax.relaytrax.domain.calls

import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CapabilitySnapshot
import com.moltrax.relaytrax.domain.CapabilityStatus
import com.moltrax.relaytrax.domain.ConsentSnapshot
import com.moltrax.relaytrax.domain.PermissionKind

/**
 * Decides which optional fields may appear in a call notice.
 *
 * `CATEGORY` is always included. Duration, number, contact and SIM are each opt-in and also
 * need their platform permission. The result becomes `CallFields.includedFields`: a field in
 * the set whose value is missing is shown as unknown, a field outside it is simply not shown.
 */
object CallFieldPolicy {

    fun allowedFields(
        consent: ConsentSnapshot,
        capability: CapabilitySnapshot,
        selectedFields: Set<CallField>,
        availableFields: Set<CallField>,
    ): Set<CallField> {
        val allowed = linkedSetOf(CallField.CATEGORY)
        if (!consent.enabled) return allowed
        for (field in CallField.entries) {
            if (field == CallField.CATEGORY) continue
            if (field in selectedFields && field in availableFields && permitted(field, capability)) {
                allowed += field
            }
        }
        return allowed
    }

    /** The fields the platform can supply at all with the permissions currently held. */
    fun availableFor(capability: CapabilitySnapshot): Set<CallField> =
        CallField.entries.filterTo(linkedSetOf()) { permitted(it, capability) }

    private fun permitted(field: CallField, capability: CapabilitySnapshot): Boolean {
        fun ready(kind: PermissionKind) = capability.permissions[kind] == CapabilityStatus.READY
        return when (field) {
            CallField.CATEGORY, CallField.DURATION, CallField.NUMBER -> ready(PermissionKind.READ_CALL_LOG)
            CallField.SIM -> ready(PermissionKind.READ_PHONE_STATE)
            CallField.CONTACT -> ready(PermissionKind.READ_CONTACTS)
        }
    }
}
