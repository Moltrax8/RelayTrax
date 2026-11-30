package com.moltrax.relaytrax.domain.format

import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SmsFields
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The only place notice text is built. Plain text, no markup, so nothing in a field can be
 * interpreted as formatting. Only fields the user approved and the platform supplied appear.
 */
object NoticeFormatter {

    private val timeFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx", Locale.ROOT)

    /** Same notice and same [zone] always give the same text, for preview and for sending. */
    fun format(notice: SafeNotice, zone: ZoneId): Outcome<String> {
        val lines = mutableListOf<String>()
        when (val fields = notice.approvedFields) {
            is SmsFields -> {
                lines += "RelayTrax - SMS notice"
                lines += "Device: ${notice.deviceLabel}"
                lines += "Rule: ${fields.ruleLabel}"
                if (fields.simIncluded) lines += "SIM: ${fields.simLabel ?: "unknown"}"
                lines += "Message content: withheld"
            }
            is CallFields -> {
                lines += "RelayTrax - ${callTitle(fields.kind)}"
                lines += "Device: ${notice.deviceLabel}"
                // An approved field with no value is shown as unknown; an unapproved one is not shown.
                if (CallField.DURATION in fields.includedFields) {
                    lines += "Duration: ${fields.durationSeconds?.let(::duration) ?: "unknown"}"
                }
                if (CallField.CONTACT in fields.includedFields) {
                    lines += "Contact: ${fields.contactLabel ?: "unknown"}"
                }
                if (CallField.NUMBER in fields.includedFields) {
                    lines += "Number: ${fields.number ?: "unknown"}"
                }
                if (CallField.SIM in fields.includedFields) {
                    lines += "SIM: ${fields.simLabel ?: "unknown"}"
                }
            }
        }
        lines += "Time: ${timeFormat.format(notice.occurredAt.atZone(zone))}"

        val text = lines.joinToString("\n")
        return if (text.length > Limits.NOTICE_TEXT_MAX) {
            Outcome.Failure(Failure(FailureKind.VERIFICATION, "Notice text is too long"))
        } else {
            Outcome.Success(text)
        }
    }

    private fun callTitle(kind: CallKind): String = when (kind) {
        CallKind.INCOMING -> "Incoming call"
        CallKind.OUTGOING -> "Outgoing call"
        CallKind.MISSED -> "Missed call"
        CallKind.REJECTED -> "Rejected call"
        CallKind.BLOCKED -> "Blocked call"
    }

    private fun duration(seconds: Long): String {
        val minutes = seconds / 60
        val rest = seconds % 60
        return if (minutes == 0L) "${rest}s" else "${minutes}m ${rest}s"
    }
}
