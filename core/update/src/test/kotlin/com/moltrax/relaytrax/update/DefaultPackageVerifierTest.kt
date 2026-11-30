package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.DownloadedApk
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.SignerTrust
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val SIGNER_A = "a".repeat(64)
private val SIGNER_B = "b".repeat(64)
private const val PACKAGE = "com.moltrax.relaytrax"

class DefaultPackageVerifierTest {

    private val dir: File = Files.createTempDirectory("relay-verify").toFile().also { it.deleteOnExit() }
    private val bytes = ByteArray(2_048) { (it % 199).toByte() }
    private val file = File(dir, "relaytrax-10001.apk").also { it.writeBytes(bytes) }
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    private val trust = SignerTrust(setOf(SIGNER_A), allowDebugSigner = false)
    private val installed = InstalledIdentity(PACKAGE, 10_000, setOf(SIGNER_A))

    private var info: ApkInfo? = ApkInfo(PACKAGE, 10_001, setOf(SIGNER_A))
    private val verifier = DefaultPackageVerifier { info }

    private fun manifest(size: Long = bytes.size.toLong(), sha: String = hash, code: Int = 10_001, pkg: String = PACKAGE) =
        ReleaseManifest(1, pkg, code, "1.0.1", 29, "relaytrax-1.0.1.apk", size, sha, Instant.parse("2026-11-29T00:00:00Z"), "Notes")

    private fun apk(size: Long = bytes.size.toLong()) = DownloadedApk(file.path, size, hash)

    private suspend fun failedCheck(
        manifest: ReleaseManifest = manifest(),
        current: InstalledIdentity = installed,
        trust: SignerTrust = this.trust,
        downloaded: DownloadedApk = apk(),
    ): String {
        val outcome = verifier.verify(downloaded, manifest, current, trust)
        assertTrue(outcome.toString(), outcome is Outcome.Failure)
        val failure = (outcome as Outcome.Failure).failure
        assertEquals(FailureKind.VERIFICATION, failure.kind)
        return failure.safeMessage
    }

    @Test
    fun anApkThatMatchesEveryCheckIsVerified() = runTest {
        val verified = (verifier.verify(apk(), manifest(), installed, trust) as Outcome.Success).value
        assertEquals(setOf(SIGNER_A), verified.signerSha256)
        assertEquals(10_001, verified.manifest.versionCode)
    }

    @Test
    fun aFileChangedAfterDownloadIsCaughtByTheIndependentRehash() = runTest {
        file.writeBytes(bytes.copyOf().also { it[0] = (it[0] + 1).toByte() })
        assertTrue(failedCheck().endsWith("hash"))
    }

    @Test
    fun aWrongSizeOrMissingFileFails() = runTest {
        assertTrue(failedCheck(manifest = manifest(size = 4_096)).endsWith("size"))
        file.delete()
        assertTrue(failedCheck().endsWith("file"))
    }

    @Test
    fun anUnreadableApkFails() = runTest {
        info = null
        assertTrue(failedCheck().endsWith("readable"))
    }

    @Test
    fun aDifferentPackageFails() = runTest {
        info = ApkInfo("com.evil.app", 10_001, setOf(SIGNER_A))
        assertTrue(failedCheck().endsWith("package"))
        info = ApkInfo(PACKAGE, 10_001, setOf(SIGNER_A))
        assertTrue(failedCheck(current = installed.copy(packageName = "com.other.app")).endsWith("package"))
    }

    @Test
    fun anOlderEqualOrMismatchedVersionFails() = runTest {
        info = ApkInfo(PACKAGE, 10_000, setOf(SIGNER_A))
        assertTrue(failedCheck(manifest = manifest(code = 10_000)).endsWith("version"))
        info = ApkInfo(PACKAGE, 9_000, setOf(SIGNER_A))
        assertTrue(failedCheck(manifest = manifest(code = 9_000)).endsWith("version"))
        info = ApkInfo(PACKAGE, 10_005, setOf(SIGNER_A))
        assertTrue(failedCheck().endsWith("version"))
    }

    @Test
    fun aSignerTheBuildDoesNotExpectFailsEvenWhenItMatchesTheInstalledOne() = runTest {
        info = ApkInfo(PACKAGE, 10_001, setOf(SIGNER_B))
        assertTrue(failedCheck(current = installed.copy(signerSha256 = setOf(SIGNER_B))).contains("signerKnown"))
    }

    @Test
    fun aDifferentSignerThanTheInstalledAppFailsEvenIfExpected() = runTest {
        val both = SignerTrust(setOf(SIGNER_A, SIGNER_B), allowDebugSigner = false)
        info = ApkInfo(PACKAGE, 10_001, setOf(SIGNER_B))
        assertTrue(failedCheck(trust = both).endsWith("signerMatchesInstalled"))
    }

    @Test
    fun anExtraOrMissingSignerFails() = runTest {
        val both = SignerTrust(setOf(SIGNER_A, SIGNER_B), allowDebugSigner = false)
        info = ApkInfo(PACKAGE, 10_001, setOf(SIGNER_A, SIGNER_B))
        assertTrue(failedCheck(trust = both).endsWith("signerMatchesInstalled"))
        info = ApkInfo(PACKAGE, 10_001, emptySet())
        assertTrue(failedCheck().contains("signer"))
    }
}
