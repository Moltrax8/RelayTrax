package com.moltrax.relaytrax.domain

/** Supported call categories. Unknown platform values are rejected by policy. */
enum class CallKind {
    INCOMING,
    OUTGOING,
    MISSED,
    REJECTED,
    BLOCKED,
}

/** Fields a user can approve for a call notice. CATEGORY is mandatory. */
enum class CallField {
    CATEGORY,
    DURATION,
    CONTACT,
    SIM,
    NUMBER,
}
