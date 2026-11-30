package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.UpdateHistoryItem
import com.moltrax.relaytrax.domain.UpdateOutcome
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.domain.ports.InstallLauncher
import com.moltrax.relaytrax.domain.ports.ReleaseSource
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P10-02 updater negative path: the real downloader, verifier and coordinator wired together.
 * Whatever goes wrong, the installer is never opened and no downloaded file is left behind.
 */
class UpdateNegativePathTest {

    private val trusted = "d".repeat(64)
    private val stranger = "e".repeat(64)
    private val payload = ByteArray(4_096) { (it % 241).toByte() }
    private val dir = Files.createTempDirectory("relay-negative").toFile().also { it.deleteOnExit() }
    private val http = FakeUpdateHttp()
    private val recorded = mutableListOf<UpdateHistoryItem>()
    private var launches = 0
    private var apkSigner = setOf(trusted)

    private val candidate = ReleaseCandidate(
        ReleaseManifest(
            1, "com.moltrax.relaytrax", 5, "1.0.5", 29, "relaytrax-1.0.5.apk", payload.size.toLong(),
            MessageDigest.getInstance("SHA-256").digest(payload).toHex(),
            Instant.parse("2026-11-29T00:00:00Z"), "Notes",
        ),
        "https://github.com/Moltrax8/RelayTrax/releases/download/v5/relaytrax-1.0.5.apk",
    )

    private val coordinator = UpdateCoordinator(
        source = object : ReleaseSource {
            override suspend fun fetchStable(force: Boolean) = Outcome.Success<ReleaseCandidate?>(candidate)
        },
        downloader = ApkDownloader(http, dir) { Long.MAX_VALUE },
        verifier = DefaultPackageVerifier { ApkInfo("com.moltrax.relaytrax", 5, apkSigner) },
        launcher = object : InstallLauncher {
            override fun canRequestInstall() = true
            override suspend fun launch(apk: VerifiedApk): Outcome<InstallHandoff> {
                launches++
                return Outcome.Success(InstallHandoff.Launched)
            }
        },
        history = object : UpdateHistoryStore {
            override suspend fun record(item: UpdateHistoryItem): Outcome<Unit> {
                recorded += item
                return Outcome.Success(Unit)
            }
            override suspend fun recent(limit: Int) = recorded.reversed().take(limit)
        },
        settings = InMemorySettingsStore(),
        installed = { InstalledIdentity("com.moltrax.relaytrax", 4, setOf(trusted)) },
        deviceApiLevel = 35,
        trust = SignerTrust(setOf(trusted), allowDebugSigner = false),
        clock = FixedClock(Instant.parse("2026-11-30T00:00:00Z")),
    )

    private fun leftovers() = dir.listFiles()?.size ?: 0

    @Test
    fun aTamperedDownloadOfTheRightSizeIsRejectedBeforeVerificationAndNothingIsLeft() = runTest {
        http.streamChunks = listOf(payload.copyOf().also { it[100] = (it[100] + 1).toByte() })
        val failure = (coordinator.downloadAndVerify(candidate) as Outcome.Failure).failure
        assertEquals(FailureKind.VERIFICATION, failure.kind)
        assertEquals(UpdateOutcome.DOWNLOAD_FAILED, recorded.single().outcome)
        assertEquals(0, leftovers())
        assertEquals(0, launches)
    }

    @Test
    fun anApkSignedByAnUnexpectedKeyIsRejectedDeletedAndNeverLaunched() = runTest {
        http.streamChunks = listOf(payload)
        apkSigner = setOf(stranger)
        val failure = (coordinator.downloadAndVerify(candidate) as Outcome.Failure).failure
        assertEquals(FailureKind.VERIFICATION, failure.kind)
        assertEquals(UpdateOutcome.VERIFICATION_FAILED, recorded.single().outcome)
        assertEquals(0, leftovers())
        assertEquals(0, launches)
    }

    @Test
    fun theSameApkWithTheExpectedKeyIsVerifiedAndOnlyThenCanBeLaunched() = runTest {
        http.streamChunks = listOf(payload)
        val verified = (coordinator.downloadAndVerify(candidate) as Outcome.Success).value
        assertTrue(leftovers() > 0)
        coordinator.install(verified)
        assertEquals(1, launches)
        assertEquals(listOf(UpdateOutcome.INSTALL_LAUNCHED), recorded.map { it.outcome })
    }
}
