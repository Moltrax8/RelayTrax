package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.DownloadedApk
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.UpdateBlockReason
import com.moltrax.relaytrax.domain.UpdateDecision
import com.moltrax.relaytrax.domain.UpdateHistoryItem
import com.moltrax.relaytrax.domain.UpdateOutcome
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.domain.ports.InstallLauncher
import com.moltrax.relaytrax.domain.ports.PackageVerifier
import com.moltrax.relaytrax.domain.ports.ReleaseSource
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryHistory : UpdateHistoryStore {
    val items = mutableListOf<UpdateHistoryItem>()
    override suspend fun record(item: UpdateHistoryItem): Outcome<Unit> {
        items.add(0, item)
        return Outcome.Success(Unit)
    }
    override suspend fun recent(limit: Int) = items.take(limit)
}

private class ScriptedSource(var result: Outcome<ReleaseCandidate?>) : ReleaseSource {
    var calls = 0
    override suspend fun fetchStable(force: Boolean): Outcome<ReleaseCandidate?> {
        calls++
        return result
    }
}

private class ScriptedVerifier(var result: ((DownloadedApk, ReleaseManifest) -> Outcome<VerifiedApk>)? = null) : PackageVerifier {
    override suspend fun verify(apk: DownloadedApk, manifest: ReleaseManifest, installed: InstalledIdentity, trust: SignerTrust) =
        result?.invoke(apk, manifest) ?: Outcome.Success(VerifiedApk(apk, manifest, installed.signerSha256))
}

private class ScriptedLauncher(
    var allowed: Boolean = true,
    var result: Outcome<InstallHandoff> = Outcome.Success(InstallHandoff.Launched),
) : InstallLauncher {
    var launches = 0
    override fun canRequestInstall() = allowed
    override suspend fun launch(apk: VerifiedApk): Outcome<InstallHandoff> {
        launches++
        return result
    }
}

class UpdateCoordinatorTest {

    private val dir: File = Files.createTempDirectory("relay-coord").toFile().also { it.deleteOnExit() }
    private val clock = FixedClock(Instant.parse("2026-11-30T00:00:00Z"))
    private val settings = InMemorySettingsStore()
    private val history = MemoryHistory()
    private val http = FakeUpdateHttp()
    private val downloader = ApkDownloader(http, dir) { Long.MAX_VALUE }
    private val signer = "a".repeat(64)
    private var current = InstalledIdentity("com.moltrax.relaytrax", 10_000, setOf(signer))
    private val payload = ByteArray(3_000) { (it % 97).toByte() }
    private val source = ScriptedSource(Outcome.Success(null))
    private val verifier = ScriptedVerifier()
    private val launcher = ScriptedLauncher()
    private val coordinator = UpdateCoordinator(
        source, downloader, verifier, launcher, history, settings, { current }, 35,
        SignerTrust(setOf(signer), allowDebugSigner = false), clock,
    )

    private fun candidate(code: Int = 10_001, minSdk: Int = 29, pkg: String = "com.moltrax.relaytrax") = ReleaseCandidate(
        ReleaseManifest(
            1, pkg, code, "1.0.1", minSdk, "relaytrax-1.0.1.apk", payload.size.toLong(),
            MessageDigest.getInstance("SHA-256").digest(payload).toHex(),
            Instant.parse("2026-11-29T00:00:00Z"), "Notes",
        ),
        "https://github.com/Moltrax8/RelayTrax/releases/download/v1/relaytrax-1.0.1.apk",
    )

    private fun outcomes() = history.items.map { it.outcome }
    private fun leftovers() = dir.listFiles()?.size ?: 0

    @Test
    fun noReleaseMeansUpToDateAndIsRecorded() = runTest {
        val decision = (coordinator.check(force = true) as Outcome.Success).value
        assertEquals(UpdateDecision.UpToDate, decision)
        assertEquals(listOf(UpdateOutcome.CHECKED_NO_UPDATE), outcomes())
        assertEquals(clock.instant, settings.get().lastUpdateCheckAt)
    }

    @Test
    fun aNewerReleaseIsOfferedButNeverDownloadedByTheCheck() = runTest {
        source.result = Outcome.Success(candidate())
        val decision = (coordinator.check(force = true) as Outcome.Success).value
        assertTrue(decision is UpdateDecision.Available)
        assertTrue(http.requests.isEmpty())
        assertEquals(0, leftovers())
    }

    @Test
    fun anOlderWrongPackageOrTooNewForThisPhoneReleaseIsBlocked() = runTest {
        val cases = mapOf(
            candidate(code = 9_000) to UpdateBlockReason.NOT_NEWER,
            candidate(pkg = "com.other.app") to UpdateBlockReason.PACKAGE_MISMATCH,
            candidate(minSdk = 36) to UpdateBlockReason.MIN_SDK_TOO_HIGH,
        )
        for ((release, reason) in cases) {
            source.result = Outcome.Success(release)
            assertEquals(UpdateDecision.Blocked(reason), (coordinator.check(force = true) as Outcome.Success).value)
        }
    }

    @Test
    fun aFailedLookupIsReturnedAndDoesNotMarkTheCheckTime() = runTest {
        source.result = Outcome.Failure(Failure(FailureKind.TRANSIENT_NETWORK, "offline"))
        assertTrue(coordinator.check(force = true) is Outcome.Failure)
        assertNull(settings.get().lastUpdateCheckAt)
    }

    @Test
    fun theLaunchCheckIsSkippedWithinFifteenMinutesAndRunsAfter() = runTest {
        coordinator.checkOnLaunch()
        assertEquals(1, source.calls)
        clock.instant = clock.instant.plus(Duration.ofMinutes(5))
        assertEquals(UpdateDecision.UpToDate, (coordinator.checkOnLaunch() as Outcome.Success).value)
        assertEquals(1, source.calls)
        clock.instant = clock.instant.plus(Duration.ofMinutes(15))
        coordinator.checkOnLaunch()
        assertEquals(2, source.calls)
    }

    @Test
    fun aVerifiedDownloadIsKeptReadyForInstall() = runTest {
        http.streamChunks = listOf(payload)
        val verified = (coordinator.downloadAndVerify(candidate()) as Outcome.Success).value
        assertTrue(File(verified.apk.path).isFile)
        assertEquals(emptyList<UpdateOutcome>(), outcomes())
    }

    @Test
    fun aDownloadFailureIsRecordedAndLeavesNothing() = runTest {
        http.streamChunks = listOf(payload.copyOf(10))
        assertTrue(coordinator.downloadAndVerify(candidate()) is Outcome.Failure)
        assertEquals(listOf(UpdateOutcome.DOWNLOAD_FAILED), outcomes())
        assertEquals(0, leftovers())
    }

    @Test
    fun aVerificationFailureDeletesTheFileAndIsRecorded() = runTest {
        http.streamChunks = listOf(payload)
        verifier.result = { _, _ -> Outcome.Failure(Failure(FailureKind.VERIFICATION, "The update failed verification: signerKnown")) }
        assertTrue(coordinator.downloadAndVerify(candidate()) is Outcome.Failure)
        assertEquals(listOf(UpdateOutcome.VERIFICATION_FAILED), outcomes())
        assertNotNull(history.items.single().safeFailure)
        assertEquals(0, leftovers())
    }

    private suspend fun verified(): VerifiedApk {
        http.streamChunks = listOf(payload)
        return (coordinator.downloadAndVerify(candidate()) as Outcome.Success).value
    }

    @Test
    fun installOpensTheSystemInstallerAndOnlyRecordsALaunch() = runTest {
        val apk = verified()
        assertEquals(InstallHandoff.Launched, (coordinator.install(apk) as Outcome.Success).value)
        assertEquals(listOf(UpdateOutcome.INSTALL_LAUNCHED), outcomes())
    }

    @Test
    fun withoutThePermissionNothingIsLaunchedOrRecorded() = runTest {
        val apk = verified()
        launcher.allowed = false
        assertEquals(InstallHandoff.NeedsInstallPermission, (coordinator.install(apk) as Outcome.Success).value)
        assertEquals(0, launcher.launches)
        assertTrue(history.items.isEmpty())
    }

    @Test
    fun cancelledDeniedAndFailedHandoffsAreRecordedAsSuch() = runTest {
        val apk = verified()
        launcher.result = Outcome.Success(InstallHandoff.Cancelled)
        coordinator.install(apk)
        launcher.result = Outcome.Success(InstallHandoff.Denied)
        coordinator.install(apk)
        launcher.result = Outcome.Failure(Failure(FailureKind.UNSUPPORTED, "No installer"))
        coordinator.install(apk)
        assertEquals(
            listOf(UpdateOutcome.INSTALL_FAILED, UpdateOutcome.INSTALL_FAILED, UpdateOutcome.INSTALL_CANCELLED),
            outcomes(),
        )
    }

    @Test
    fun aLaunchAloneIsNeverReportedAsInstalled() = runTest {
        coordinator.install(verified())
        assertNull((coordinator.reconcileInstalledVersion() as Outcome.Success).value)
        assertTrue(UpdateOutcome.INSTALLED !in outcomes())
        assertTrue(leftovers() > 0)
    }

    @Test
    fun onceTheNewVersionIsInstalledItIsRecordedOnceAndTheFileIsRemoved() = runTest {
        coordinator.install(verified())
        current = current.copy(versionCode = 10_001)
        assertEquals(UpdateOutcome.INSTALLED, (coordinator.reconcileInstalledVersion() as Outcome.Success).value)
        assertEquals(0, leftovers())
        assertNull((coordinator.reconcileInstalledVersion() as Outcome.Success).value)
        assertEquals(1, outcomes().count { it == UpdateOutcome.INSTALLED })
    }

    @Test
    fun withNoLaunchedInstallThereIsNothingToReconcile() = runTest {
        assertNull((coordinator.reconcileInstalledVersion() as Outcome.Success).value)
    }
}
