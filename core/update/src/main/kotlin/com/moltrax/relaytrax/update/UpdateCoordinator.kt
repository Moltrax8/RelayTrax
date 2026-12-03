package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.DownloadedApk
import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.UpdateDecision
import com.moltrax.relaytrax.domain.UpdateHistoryItem
import com.moltrax.relaytrax.domain.UpdateOutcome
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.domain.policy.UpdatePolicy
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.InstallLauncher
import com.moltrax.relaytrax.domain.ports.PackageVerifier
import com.moltrax.relaytrax.domain.ports.ReleaseSource
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import java.time.Duration

/**
 * Runs an update from lookup to the system installer's confirmation, and records each outcome.
 *
 * It never downloads on its own and never installs silently: the last step opens the normal
 * installer for the user. "Installed" is only recorded once the real installed version is seen.
 */
class UpdateCoordinator(
    private val source: ReleaseSource,
    private val downloader: ApkDownloader,
    private val verifier: PackageVerifier,
    private val launcher: InstallLauncher,
    private val history: UpdateHistoryStore,
    private val settings: SettingsStore,
    private val installed: suspend () -> InstalledIdentity,
    private val deviceApiLevel: Int,
    private val trust: SignerTrust,
    private val clock: Clock,
) {

    /** At launch: skipped if the last check was within fifteen minutes, and never downloads anything. */
    suspend fun checkOnLaunch(): Outcome<UpdateDecision> {
        val last = settings.get().lastUpdateCheckAt
        if (last != null && Duration.between(last, clock.now()) < Duration.ofMinutes(Limits.UPDATE_CHECK_CACHE_MINUTES)) {
            return Outcome.Success(UpdateDecision.UpToDate)
        }
        return check(force = false)
    }

    suspend fun check(force: Boolean): Outcome<UpdateDecision> {
        val current = installed()
        val candidate = when (val found = source.fetchStable(force)) {
            is Outcome.Failure -> return found
            is Outcome.Success -> found.value
        }
        settings.update { Outcome.Success(it.copy(lastUpdateCheckAt = clock.now())) }
        if (candidate == null) {
            record(current.versionCode, "current", UpdateOutcome.CHECKED_NO_UPDATE, null)
            return Outcome.Success(UpdateDecision.UpToDate)
        }
        val decision = UpdatePolicy.evaluate(current, candidate, deviceApiLevel)
        if (decision !is UpdateDecision.Available) {
            record(current.versionCode, "current", UpdateOutcome.CHECKED_NO_UPDATE, null)
        }
        return Outcome.Success(decision)
    }

    /** Downloads and verifies; only a [VerifiedApk] can reach [install]. */
    suspend fun downloadAndVerify(
        candidate: ReleaseCandidate,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Outcome<VerifiedApk> {
        val current = installed()
        val apk: DownloadedApk = when (val downloaded = downloader.download(candidate, onProgress)) {
            is Outcome.Failure -> {
                record(candidate.versionCode, candidate.versionName, UpdateOutcome.DOWNLOAD_FAILED, downloaded.failure.safeMessage)
                return downloaded
            }
            is Outcome.Success -> downloaded.value
        }
        return when (val verified = verifier.verify(apk, candidate.manifest, current, trust)) {
            is Outcome.Failure -> {
                downloader.cleanup()
                record(candidate.versionCode, candidate.versionName, UpdateOutcome.VERIFICATION_FAILED, verified.failure.safeMessage)
                verified
            }
            is Outcome.Success -> verified
        }
    }

    suspend fun install(apk: VerifiedApk): Outcome<InstallHandoff> {
        val manifest = apk.manifest
        if (!launcher.canRequestInstall()) return Outcome.Success(InstallHandoff.NeedsInstallPermission)
        val result = launcher.launch(apk)
        val outcome = when (result) {
            is Outcome.Failure -> UpdateOutcome.INSTALL_FAILED
            is Outcome.Success -> when (result.value) {
                InstallHandoff.Launched -> UpdateOutcome.INSTALL_LAUNCHED
                InstallHandoff.Cancelled -> UpdateOutcome.INSTALL_CANCELLED
                InstallHandoff.Denied, InstallHandoff.NeedsInstallPermission -> UpdateOutcome.INSTALL_FAILED
            }
        }
        record(manifest.versionCode, manifest.versionName, outcome, (result as? Outcome.Failure)?.failure?.safeMessage)
        return result
    }

    /**
     * After a restart: if the last launched install is now the installed version, record it and clear
     * the downloaded file. A launch alone proves nothing, so it is never recorded as installed.
     */
    suspend fun reconcileInstalledVersion(): Outcome<UpdateOutcome?> {
        val current = installed()
        val recent = history.recent(Limits.UPDATE_HISTORY_RECENT)
        val launched = recent.firstOrNull { it.outcome == UpdateOutcome.INSTALL_LAUNCHED } ?: return Outcome.Success(null)
        val alreadyConfirmed = recent.any { it.outcome == UpdateOutcome.INSTALLED && it.versionCode == launched.versionCode }
        if (alreadyConfirmed || current.versionCode < launched.versionCode) return Outcome.Success(null)
        record(launched.versionCode, launched.versionName, UpdateOutcome.INSTALLED, null)
        downloader.cleanup()
        return Outcome.Success(UpdateOutcome.INSTALLED)
    }

    private suspend fun record(versionCode: Int, versionName: String, outcome: UpdateOutcome, failure: String?) {
        try {
            history.record(
                UpdateHistoryItem(
                    versionCode = versionCode.coerceAtLeast(1),
                    versionName = versionName.take(64).ifBlank { "unknown" },
                    outcome = outcome,
                    occurredAt = clock.now(),
                    safeFailure = failure?.take(256)?.takeIf { it.isNotBlank() },
                ),
            )
        } catch (error: IllegalArgumentException) {
            // History is a convenience; a value it refuses never blocks an update.
        }
    }
}
