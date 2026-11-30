package com.moltrax.relaytrax.domain

/**
 * The only source of current disclosure and feature policy versions.
 *
 * Bump a value only with an ADR and a migration note. Consent is never silently upgraded.
 */
object PolicyVersions {
    const val DISCLOSURE: Int = 1
    const val SMS_NOTICE: Int = 1
    const val CALL_NOTICE: Int = 1
}
