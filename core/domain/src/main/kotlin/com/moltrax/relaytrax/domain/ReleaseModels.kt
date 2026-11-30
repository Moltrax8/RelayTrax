package com.moltrax.relaytrax.domain

/** The acceptance IDs a release needs, split by gate. The sets must be non-empty and disjoint; the gate checks. */
data class ReleaseRequirements(
    val software: Set<String>,
    val hardware: Set<String>,
    val release: Set<String>,
)

/** Everything known about the release candidate: every acceptance record, the physical tests, and the artifact check. */
data class ReleaseEvidence(
    val acceptance: List<AcceptanceRecord>,
    val deviceTests: List<DeviceTestRecord>,
    /** The result of the build-time artifact verification. The gate consumes it and never re-verifies bytes. */
    val artifact: VerificationReport,
) {
    init {
        require(acceptance.size <= MAX_ACCEPTANCE) { "at most $MAX_ACCEPTANCE acceptance records" }
        require(deviceTests.size <= MAX_DEVICE_TESTS) { "at most $MAX_DEVICE_TESTS device tests" }
    }

    companion object {
        const val MAX_ACCEPTANCE = 200
        const val MAX_DEVICE_TESTS = 100
    }
}

/** The owner's explicit decisions. Nothing here is ever assumed; a missing decision is a refusal. */
data class ReleaseAuthorization(
    val ownerApprovedVisibility: Boolean,
    val ownerApprovedPublication: Boolean,
    val signingAuthorized: Boolean,
)

sealed interface ReleaseDecision {
    data object Approved : ReleaseDecision

    /** [reasons] are safe codes of 1..64 characters, never free text from evidence. */
    data class Blocked(val reasons: Set<String>) : ReleaseDecision {
        init {
            require(reasons.isNotEmpty()) { "a blocked decision needs at least one reason" }
            require(reasons.all { it.length in 1..64 }) { "reason codes are 1..64 characters" }
        }
    }
}
