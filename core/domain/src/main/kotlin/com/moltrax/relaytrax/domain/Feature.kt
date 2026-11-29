package com.moltrax.relaytrax.domain

/**
 * Product features whose platform capabilities are evaluated independently.
 *
 * P00 evaluates readiness only. It does not collect, store or forward communications.
 */
enum class Feature {
    SMS_NOTICE,
    CALL_SUMMARY,
}
