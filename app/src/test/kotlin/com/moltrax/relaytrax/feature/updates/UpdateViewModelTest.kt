package com.moltrax.relaytrax.feature.updates

import com.moltrax.relaytrax.domain.InstallHandoff
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.UpdateHistoryItem
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.domain.ports.InstallLauncher
import com.moltrax.relaytrax.domain.ports.PackageVerifier
import com.moltrax.relaytrax.domain.ports.ReleaseSource
import com.moltrax.relaytrax.domain.ports.UpdateHistoryStore
import com.moltrax.relaytrax.domain.testing.FixedClock
import com.moltrax.relaytrax.domain.testing.InMemorySettingsStore
import com.moltrax.relaytrax.update.ApkDownloader
import com.moltrax.relaytrax.update.UpdateCoordinator
import com.moltrax.relaytrax.update.UpdateHttp
import com.moltrax.relaytrax.update.UpdateHttpResponse
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateViewModelTest {

    private val payload = ByteArray(2_000) { (it % 89).toByte() }
    private val signer = "c".repeat(64)
    private val manifest = ReleaseManifest(
        1, "com.moltrax.relaytrax", 2, "1.0.1", 29, "relaytrax-1.0.1.apk", payload.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) },
        Instant.parse("2026-11-29T00:00:00Z"), "Notes",
    )
    private val candidate = ReleaseCandidate(manifest, "https://github.com/Moltrax8/RelayTrax/releases/download/v1/relaytrax-1.0.1.apk")
    private var canInstall = true
    private val recorded = mutableListOf<UpdateHistoryItem>()

    private val http = object : UpdateHttp {
        var streams = 0
        override suspend fun getBytes(url: String, accept: String?, maxBytes: Long) = UpdateHttpResponse(404, ByteArray(0))
        override suspend fun stream(url: String, maxBytes: Long, sink: (ByteArray, Int) -> Unit): Int {
            streams++
            sink(payload, payload.size)
            return 200
        }
    }

    private fun coordinator() = UpdateCoordinator(
        source = object : ReleaseSource {
            override suspend fun fetchStable(force: Boolean) = Outcome.Success<ReleaseCandidate?>(candidate)
        },
        downloader = ApkDownloader(http, Files.createTempDirectory("relay-vm").toFile()) { Long.MAX_VALUE },
        verifier = object : PackageVerifier {
            override suspend fun verify(
                apk: com.moltrax.relaytrax.domain.DownloadedApk,
                manifest: ReleaseManifest,
                installed: InstalledIdentity,
                trust: SignerTrust,
            ) = Outcome.Success(VerifiedApk(apk, manifest, installed.signerSha256))
        },
        launcher = object : InstallLauncher {
            override fun canRequestInstall() = canInstall
            override suspend fun launch(apk: VerifiedApk) = Outcome.Success(InstallHandoff.Launched)
        },
        history = object : UpdateHistoryStore {
            override suspend fun record(item: UpdateHistoryItem): Outcome<Unit> {
                recorded.add(0, item)
                return Outcome.Success(Unit)
            }
            override suspend fun recent(limit: Int) = recorded.take(limit)
        },
        settings = InMemorySettingsStore(),
        installed = { InstalledIdentity("com.moltrax.relaytrax", 1, setOf(signer)) },
        deviceApiLevel = 35,
        trust = SignerTrust(setOf(signer), allowDebugSigner = false),
        clock = FixedClock(Instant.parse("2026-11-30T00:00:00Z")),
    )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun withoutSignerTrustTheScreenIsUnavailableAndCheckDoesNothing() {
        val vm = UpdateViewModel(null)
        assertEquals(UpdateUi.Unavailable, vm.state.value)
        vm.check()
        assertEquals(UpdateUi.Unavailable, vm.state.value)
    }

    @Test
    fun checkingOffersTheReleaseButNeverDownloadsOnItsOwn() {
        val vm = UpdateViewModel(coordinator())
        assertEquals(UpdateUi.Idle, vm.state.value)
        vm.check()
        assertEquals(UpdateUi.Available(candidate), vm.state.value)
        assertEquals(0, http.streams)
    }

    @Test
    fun aTapDownloadsVerifiesAndInstallOpensTheInstallerWithoutClaimingInstalled() {
        val vm = UpdateViewModel(coordinator())
        vm.check()
        vm.download(candidate)
        val ready = vm.state.value as UpdateUi.Ready
        vm.install(ready.apk)
        assertEquals(UpdateUi.InstallerOpened, vm.state.value)
        assertTrue(recorded.none { it.outcome == com.moltrax.relaytrax.domain.UpdateOutcome.INSTALLED })
    }

    @Test
    fun missingInstallPermissionKeepsTheVerifiedFileAndAsksTheUser() {
        val vm = UpdateViewModel(coordinator())
        vm.check()
        vm.download(candidate)
        val ready = vm.state.value as UpdateUi.Ready
        canInstall = false
        vm.install(ready.apk)
        assertEquals(UpdateUi.NeedsInstallPermission(ready.apk), vm.state.value)
        canInstall = true
        vm.install(ready.apk)
        assertEquals(UpdateUi.InstallerOpened, vm.state.value)
    }
}
