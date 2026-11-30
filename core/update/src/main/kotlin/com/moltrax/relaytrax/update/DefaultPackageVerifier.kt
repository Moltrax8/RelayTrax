package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.DownloadedApk
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.InstalledIdentity
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseManifest
import com.moltrax.relaytrax.domain.SignerTrust
import com.moltrax.relaytrax.domain.VerificationCheck
import com.moltrax.relaytrax.domain.VerificationReport
import com.moltrax.relaytrax.domain.VerifiedApk
import com.moltrax.relaytrax.domain.ports.PackageVerifier
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the platform reports about an APK file: its identity and the SHA-256 of every signing certificate. */
data class ApkInfo(
    val packageName: String,
    val versionCode: Int,
    val signerSha256: Set<String>,
)

/** Reads an APK's identity. The Android implementation uses the package manager's signing APIs. */
fun interface ApkInspector {
    /** Null when the file is not a readable APK. */
    fun inspect(path: String): ApkInfo?
}

/**
 * Independent verification of a finished download, using only trust that came from the build.
 *
 * It re-hashes the file itself rather than believing the downloader, then requires the package to
 * match the installed one, the version to be strictly higher, every signing certificate to be one
 * the build expects, and the signer set to equal the installed one. There is no trust on first use:
 * nothing about the expected signer comes from the download or from an earlier update.
 */
class DefaultPackageVerifier(
    private val inspector: ApkInspector,
) : PackageVerifier {

    override suspend fun verify(
        apk: DownloadedApk,
        manifest: ReleaseManifest,
        installed: InstalledIdentity,
        trust: SignerTrust,
    ): Outcome<VerifiedApk> = withContext(Dispatchers.IO) {
        val file = File(apk.path)
        val checks = mutableListOf<VerificationCheck>()
        fun check(name: String, passed: Boolean): Boolean {
            checks += VerificationCheck(name, passed)
            return passed
        }

        val exists = check("file", file.isFile)
        val size = exists && check("size", file.length() == manifest.sizeBytes && apk.sizeBytes == manifest.sizeBytes)
        val hash = size && check("hash", sha256(file) == manifest.sha256)
        val info = if (hash) inspector.inspect(apk.path) else null
        val readable = hash && check("readable", info != null)
        if (readable && info != null) {
            check("package", info.packageName == manifest.packageName && info.packageName == installed.packageName)
            check("version", info.versionCode == manifest.versionCode && info.versionCode > installed.versionCode)
            check("signerKnown", info.signerSha256.isNotEmpty() && info.signerSha256.all { it in trust.expectedSha256 })
            check("signerMatchesInstalled", info.signerSha256 == installed.signerSha256)
        }

        val report = VerificationReport(checks)
        if (!report.passed || info == null) {
            return@withContext Outcome.Failure(
                Failure(FailureKind.VERIFICATION, "The update failed verification: ${report.firstFailure ?: "unreadable"}"),
            )
        }
        Outcome.Success(VerifiedApk(apk, manifest, info.signerSha256))
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }
}
