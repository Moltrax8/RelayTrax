package com.moltrax.relaytrax.domain

import java.time.Instant

/**
 * The stable release manifest, `relaytrax-release.json`. Every field is validated here, so a value
 * that exists is a value that is allowed. The APK signing identity, not this file, is the anchor of
 * trust; the hash only detects a download that does not match what was published.
 */
data class ReleaseManifest(
    val schema: Int,
    val packageName: String,
    val versionCode: Int,
    val versionName: String,
    val minSdk: Int,
    val assetName: String,
    val sizeBytes: Long,
    val sha256: String,
    val releasedAt: Instant,
    val changelog: String,
) {
    init {
        require(schema == 1) { "unsupported manifest schema" }
        require(packageName.length in 1..Limits.PACKAGE_NAME_MAX && PACKAGE_PATTERN.matches(packageName)) {
            "package name is not a dotted Java package name"
        }
        require(versionCode >= 1) { "version code must be positive" }
        Validation.requireBounded(versionName, 1, Limits.RELEASE_VERSION_NAME_MAX, "versionName")
        require(minSdk >= Limits.MIN_ANDROID_API) { "minSdk is below the supported minimum" }
        require(ASSET_PATTERN.matches(assetName)) { "asset name is not allowed" }
        require(sizeBytes in 1..Limits.MAX_APK_BYTES) { "size is outside the allowed range" }
        require(HASH_PATTERN.matches(sha256)) { "sha256 must be 64 lowercase hex characters" }
        require(changelog.length in 1..Limits.MAX_CHANGELOG_CHARACTERS) { "changelog length is out of range" }
        require(changelog.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }) {
            "changelog contains control characters"
        }
    }

    companion object {
        val PACKAGE_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
        val ASSET_PATTERN = Regex("^relaytrax-[0-9A-Za-z._-]+\\.apk$")
        val HASH_PATTERN = Regex("^[0-9a-f]{64}$")
    }
}

/** A manifest plus the download address taken from the validated GitHub asset, never from the manifest. */
data class ReleaseCandidate(
    val manifest: ReleaseManifest,
    val downloadUrl: String,
) {
    init {
        require(downloadUrl.length in 1..Limits.RELEASE_DOWNLOAD_URL_MAX && downloadUrl.startsWith("https://")) {
            "download url must be https and bounded"
        }
    }

    val packageName: String get() = manifest.packageName
    val minSdk: Int get() = manifest.minSdk
    val versionCode: Int get() = manifest.versionCode
    val versionName: String get() = manifest.versionName
}

/** What is installed right now, read from the platform. */
data class InstalledIdentity(
    val packageName: String,
    val versionCode: Int,
    val signerSha256: Set<String>,
)

enum class UpdateBlockReason { PACKAGE_MISMATCH, NOT_NEWER, MIN_SDK_TOO_HIGH }

sealed interface UpdateDecision {
    data object UpToDate : UpdateDecision
    data class Available(val candidate: ReleaseCandidate) : UpdateDecision
    data class Blocked(val reason: UpdateBlockReason) : UpdateDecision
}

/**
 * The signing certificates an update must carry, from the build, never from anything downloaded.
 * One to eight lowercase SHA-256 values. A debug build trusts the debug certificate set and says so.
 */
data class SignerTrust(
    val expectedSha256: Set<String>,
    val allowDebugSigner: Boolean,
) {
    init {
        require(expectedSha256.size in 1..Limits.MAX_SIGNER_CERTIFICATES) { "one to eight signer hashes are required" }
        require(expectedSha256.all { ReleaseManifest.HASH_PATTERN.matches(it) }) {
            "signer hashes must be 64 lowercase hex characters"
        }
    }

    companion object {
        /**
         * Parses the build-time list: comma separated, trimmed, lowercased, every entry validated.
         * A missing or malformed value is a failure, so a release build cannot ship without it.
         */
        fun parseList(raw: String?): Outcome<Set<String>> {
            val entries = raw?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()
            val valid = entries.isNotEmpty() &&
                entries.size <= Limits.MAX_SIGNER_CERTIFICATES &&
                entries.all { ReleaseManifest.HASH_PATTERN.matches(it) }
            return if (valid) {
                Outcome.Success(entries.toSet())
            } else {
                Outcome.Failure(Failure(FailureKind.VALIDATION, "The expected signer hashes are missing or malformed"))
            }
        }
    }
}

/** A finished download, not yet trusted. [path] is an app-private file. */
data class DownloadedApk(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
)

/** A download that passed every check. Only this type can be handed to the installer. */
data class VerifiedApk(
    val apk: DownloadedApk,
    val manifest: ReleaseManifest,
    val signerSha256: Set<String>,
)

sealed interface InstallHandoff {
    /** The system installer was opened for the user to confirm. It is not proof of installation. */
    data object Launched : InstallHandoff
    data object NeedsInstallPermission : InstallHandoff
    data object Denied : InstallHandoff
    data object Cancelled : InstallHandoff
}

data class VerificationCheck(val name: String, val passed: Boolean)

data class VerificationReport(val checks: List<VerificationCheck>) {
    val passed: Boolean get() = checks.isNotEmpty() && checks.all { it.passed }
    val firstFailure: String? get() = checks.firstOrNull { !it.passed }?.name
}
