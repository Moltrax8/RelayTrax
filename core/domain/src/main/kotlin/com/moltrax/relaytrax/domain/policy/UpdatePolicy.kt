package com.moltrax.relaytrax.domain.policy

import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.UpdateBlockReason
import com.moltrax.relaytrax.domain.UpdateDecision

/** Whether a release may be offered. There is no downgrade and no other package. */
object UpdatePolicy {

    fun evaluate(installed: InstalledIdentity, candidate: ReleaseCandidate, deviceApiLevel: Int): UpdateDecision = when {
        candidate.packageName != installed.packageName -> UpdateDecision.Blocked(UpdateBlockReason.PACKAGE_MISMATCH)
        candidate.versionCode <= installed.versionCode ->
            if (candidate.versionCode == installed.versionCode) {
                UpdateDecision.UpToDate
            } else {
                UpdateDecision.Blocked(UpdateBlockReason.NOT_NEWER)
            }
        candidate.minSdk > deviceApiLevel -> UpdateDecision.Blocked(UpdateBlockReason.MIN_SDK_TOO_HIGH)
        else -> UpdateDecision.Available(candidate)
    }
}
