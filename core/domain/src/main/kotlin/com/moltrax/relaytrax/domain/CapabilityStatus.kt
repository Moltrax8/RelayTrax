package com.moltrax.relaytrax.domain

/**
 * Independent state of one platform capability.
 *
 * [UNSUPPORTED] is a scope decision or a platform limitation. It is never inferred from a
 * transient denial, and it is never converted into a workaround.
 */
enum class CapabilityStatus {
    READY,
    DENIED,
    UNSUPPORTED,
    UNKNOWN,
}
