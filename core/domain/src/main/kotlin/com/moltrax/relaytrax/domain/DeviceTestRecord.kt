package com.moltrax.relaytrax.domain

import java.time.Instant

/** A physical test on a real phone, with what was expected and what was seen. Never holds real message data. */
data class DeviceTestRecord(
    val model: String,
    val osBuild: String,
    val miuiLabel: String?,
    val startedAt: Instant,
    val finishedAt: Instant,
    val expected: String,
    val observed: String,
    val evidencePath: String,
    val result: AcceptanceStatus,
) {
    /** Checks the record is complete and sane; a failing or blocked record can still be valid documentation. */
    fun validate(): Outcome<Unit> {
        val problem = when {
            model.isBlank() || model.length > 128 -> "model must contain 1..128 characters"
            osBuild.isBlank() || osBuild.length > 128 -> "osBuild must contain 1..128 characters"
            miuiLabel != null && (miuiLabel.isBlank() || miuiLabel.length > 64) -> "miuiLabel must contain 1..64 characters"
            finishedAt.isBefore(startedAt) -> "the test finished before it started"
            expected.isBlank() || expected.length > 1_000 -> "expected must contain 1..1000 characters"
            observed.isBlank() || observed.length > 1_000 -> "observed must contain 1..1000 characters"
            !isRepoRelative(evidencePath) -> "evidencePath must be a repository-relative path of 1..256 characters"
            else -> null
        }
        return if (problem == null) {
            Outcome.Success(Unit)
        } else {
            Outcome.Failure(Failure(FailureKind.VALIDATION, problem))
        }
    }

    companion object {
        /** A relative path inside the repository: not absolute, no drive, no `..`, no scheme, no control characters. */
        fun isRepoRelative(path: String): Boolean =
            path.length in 1..256 &&
                !path.startsWith("/") && !path.startsWith("\\") &&
                !path.contains("..") && !path.contains(":") &&
                path.none { it.isISOControl() } && path.isNotBlank()
    }
}
