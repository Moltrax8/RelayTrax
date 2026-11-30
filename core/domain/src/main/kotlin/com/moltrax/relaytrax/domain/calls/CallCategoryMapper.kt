package com.moltrax.relaytrax.domain.calls

import com.moltrax.relaytrax.domain.CallKind

enum class UnsupportedCallCategory { VOICEMAIL, ANSWERED_EXTERNALLY, UNKNOWN_PLATFORM_VALUE, INVALID }

sealed interface CategoryResult {
    data class Supported(val kind: CallKind) : CategoryResult
    data class Unsupported(val reason: UnsupportedCallCategory) : CategoryResult
}

/**
 * Maps documented `CallLog.Calls.TYPE` values. Anything else is reported as unsupported with
 * a reason; there is deliberately no "unknown" call kind to invent.
 */
object CallCategoryMapper {

    fun map(platformCategory: Int): CategoryResult = when (platformCategory) {
        1 -> CategoryResult.Supported(CallKind.INCOMING)
        2 -> CategoryResult.Supported(CallKind.OUTGOING)
        3 -> CategoryResult.Supported(CallKind.MISSED)
        4 -> CategoryResult.Unsupported(UnsupportedCallCategory.VOICEMAIL)
        5 -> CategoryResult.Supported(CallKind.REJECTED)
        6 -> CategoryResult.Supported(CallKind.BLOCKED)
        7 -> CategoryResult.Unsupported(UnsupportedCallCategory.ANSWERED_EXTERNALLY)
        in Int.MIN_VALUE..0 -> CategoryResult.Unsupported(UnsupportedCallCategory.INVALID)
        else -> CategoryResult.Unsupported(UnsupportedCallCategory.UNKNOWN_PLATFORM_VALUE)
    }
}
