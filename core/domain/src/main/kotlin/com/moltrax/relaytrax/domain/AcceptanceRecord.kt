package com.moltrax.relaytrax.domain

enum class AcceptanceStatus { PASS, FAIL, BLOCKED, NOT_RUN }

enum class AcceptanceGate { SOFTWARE, HARDWARE, RELEASE }

/**
 * One acceptance ID and what is known about it. A `PASS` is only meaningful with evidence, which
 * the release gate checks; construction only bounds the values so a bad record cannot be huge.
 */
data class AcceptanceRecord(
    val id: String,
    val gate: AcceptanceGate,
    val status: AcceptanceStatus,
    val evidence: String?,
) {
    init {
        require(id.length in 1..MAX_ID) { "id must contain 1..$MAX_ID characters" }
        evidence?.let { require(it.length in 1..MAX_EVIDENCE) { "evidence must contain 1..$MAX_EVIDENCE characters" } }
    }

    companion object {
        const val MAX_ID = 16
        const val MAX_EVIDENCE = 256
    }
}
