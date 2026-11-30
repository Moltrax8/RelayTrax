package com.moltrax.relaytrax.domain

import java.time.Instant

sealed interface NoticeFields

/**
 * Safe SMS metadata. There is deliberately no body, text, OTP or arbitrary payload slot.
 */
data class SmsFields(
    val ruleLabel: String,
    val simLabel: String?,
    val simIncluded: Boolean,
) : NoticeFields {
    init {
        Validation.requireBounded(ruleLabel, 1, 64, "ruleLabel")
        simLabel?.let { Validation.requireBounded(it, 1, 64, "simLabel") }
    }
}

/**
 * Safe call metadata containing only approved fields the platform actually supplied.
 *
 * [includedFields] records the approval decision so the formatter can distinguish an
 * approved-but-unavailable value from a field the user did not approve.
 */
data class CallFields(
    val kind: CallKind,
    val durationSeconds: Long?,
    val contactLabel: String?,
    val simLabel: String?,
    val number: String?,
    val includedFields: Set<CallField>,
) : NoticeFields {
    init {
        require(CallField.CATEGORY in includedFields) {
            "a call notice always includes the category field"
        }
        require(durationSeconds == null || durationSeconds >= 0) {
            "call duration must be null or non-negative"
        }
        contactLabel?.let { Validation.requireBounded(it, 1, 128, "contactLabel") }
        simLabel?.let { Validation.requireBounded(it, 1, 64, "simLabel") }
        number?.let { Validation.requireBounded(it, 1, 128, "number") }
    }
}

data class SafeNotice(
    val eventId: EventId,
    val deviceId: DeviceId,
    val deviceLabel: String,
    val feature: Feature,
    val occurredAt: Instant,
    val approvedFields: NoticeFields,
    val policyVersion: Int,
) {
    init {
        Validation.requireBounded(deviceLabel, 1, 64, "deviceLabel")
        require(policyVersion >= 1) { "a safe notice requires a policy version" }
        when (approvedFields) {
            is SmsFields -> require(feature == Feature.SMS_NOTICE) {
                "SMS fields require the SMS feature"
            }
            is CallFields -> require(feature == Feature.CALL_SUMMARY) {
                "call fields require the call feature"
            }
        }
    }
}
