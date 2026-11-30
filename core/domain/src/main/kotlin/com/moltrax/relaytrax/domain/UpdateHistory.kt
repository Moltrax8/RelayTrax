package com.moltrax.relaytrax.domain

import java.time.Instant

enum class UpdateOutcome {
    CHECKED_NO_UPDATE,
    DOWNLOAD_FAILED,
    VERIFICATION_FAILED,
    INSTALL_LAUNCHED,
    INSTALL_CANCELLED,
    INSTALL_FAILED,
    INSTALLED,
}

data class UpdateHistoryItem(
    val versionCode: Int,
    val versionName: String,
    val outcome: UpdateOutcome,
    val occurredAt: Instant,
    val safeFailure: String?,
) {
    init {
        require(versionCode > 0) { "version code must be positive" }
        Validation.requireBounded(versionName, 1, 64, "versionName")
        safeFailure?.let { Validation.requireBounded(it, 1, 256, "safeFailure") }
    }
}
