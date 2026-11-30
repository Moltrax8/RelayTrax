package com.moltrax.relaytrax.domain.ports

import com.moltrax.relaytrax.domain.DownloadedApk
import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.VerifiedApk

interface ReleaseSource {
    /** Stable releases only, from the fixed repository. `Success(null)` means there is nothing to offer. */
    suspend fun fetchStable(force: Boolean): Outcome<ReleaseCandidate?>
}

interface PackageVerifier {
    /** Checks bytes, identity and signer against [trust]; nothing unverified is ever handed on. */
    suspend fun verify(
        apk: DownloadedApk,
        manifest: ReleaseManifest,
        installed: InstalledIdentity,
        trust: SignerTrust,
    ): Outcome<VerifiedApk>
}

interface InstallLauncher {
    fun canRequestInstall(): Boolean

    /** Opens the normal installer for the user to confirm. There is no silent install. */
    suspend fun launch(apk: VerifiedApk): Outcome<InstallHandoff>
}
