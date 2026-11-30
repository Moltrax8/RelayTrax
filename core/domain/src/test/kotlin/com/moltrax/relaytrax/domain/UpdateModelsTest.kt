package com.moltrax.relaytrax.domain

import com.moltrax.relaytrax.domain.policy.UpdatePolicy
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateModelsTest {

    private val hash = "a".repeat(64)

    private fun manifest(
        schema: Int = 1,
        pkg: String = "com.moltrax.relaytrax",
        versionCode: Int = 10_000,
        versionName: String = "1.0.0",
        minSdk: Int = 29,
        asset: String = "relaytrax-1.0.0.apk",
        size: Long = 12_345_678,
        sha: String = hash,
        changelog: String = "Fixes.",
    ) = ReleaseManifest(schema, pkg, versionCode, versionName, minSdk, asset, size, sha, Instant.parse("2026-11-29T12:00:00Z"), changelog)

    private fun rejected(block: () -> Unit) = runCatching(block).exceptionOrNull() is IllegalArgumentException

    @Test
    fun aValidManifestIsAccepted() {
        assertEquals("com.moltrax.relaytrax", manifest().packageName)
    }

    @Test
    fun everyFieldRuleIsEnforced() {
        assertTrue(rejected { manifest(schema = 2) })
        for (pkg in listOf("", "single", "1com.x", "com..x", "com.x-y", "a".repeat(256) + ".b")) {
            assertTrue(pkg, rejected { manifest(pkg = pkg) })
        }
        assertTrue(rejected { manifest(versionCode = 0) })
        assertTrue(rejected { manifest(versionName = "") })
        assertTrue(rejected { manifest(versionName = "v".repeat(65)) })
        assertTrue(rejected { manifest(minSdk = 28) })
        for (asset in listOf("app.apk", "relaytrax-1.0.apk.zip", "../relaytrax-1.apk", "relaytrax-a/b.apk", "relaytrax-.txt")) {
            assertTrue(asset, rejected { manifest(asset = asset) })
        }
        assertTrue(rejected { manifest(size = 0) })
        assertTrue(rejected { manifest(size = Limits.MAX_APK_BYTES + 1) })
        for (sha in listOf("", "A".repeat(64), "a".repeat(63), "a".repeat(65), "g".repeat(64))) {
            assertTrue(sha, rejected { manifest(sha = sha) })
        }
        assertTrue(rejected { manifest(changelog = "") })
        assertTrue(rejected { manifest(changelog = "x".repeat(4_001)) })
        assertTrue(rejected { manifest(changelog = "bad\u0007text") })
    }

    @Test
    fun theLimitsThemselvesAreAccepted() {
        manifest(size = 1)
        manifest(size = Limits.MAX_APK_BYTES)
        manifest(changelog = "x".repeat(4_000))
        manifest(changelog = "line one\nline two\ttabbed")
        manifest(versionName = "v".repeat(64))
    }

    @Test
    fun aCandidateNeedsAnHttpsDownloadUrl() {
        assertEquals("https://github.com/x", ReleaseCandidate(manifest(), "https://github.com/x").downloadUrl)
        assertTrue(rejected { ReleaseCandidate(manifest(), "http://github.com/x") })
        assertTrue(rejected { ReleaseCandidate(manifest(), "") })
        assertTrue(rejected { ReleaseCandidate(manifest(), "https://x/" + "a".repeat(2_100)) })
    }

    @Test
    fun signerTrustTakesOneToEightLowercaseHashes() {
        assertEquals(setOf(hash), SignerTrust(setOf(hash), false).expectedSha256)
        assertTrue(rejected { SignerTrust(emptySet(), false) })
        assertTrue(rejected { SignerTrust((1..9).map { "%064x".format(it) }.toSet(), false) })
        assertTrue(rejected { SignerTrust(setOf("A".repeat(64)), false) })
        SignerTrust((1..8).map { "%064x".format(it) }.toSet(), true)
    }

    @Test
    fun theBuildTimeSignerListIsNormalizedAndAMissingOrMalformedValueFails() {
        val a = "%064x".format(1)
        val b = "%064x".format(2)
        val parsed = SignerTrust.parseList("  ${a.uppercase()} , $b ,, ") as Outcome.Success
        assertEquals(setOf(a, b), parsed.value)

        for (bad in listOf<String?>(null, "", "  ", ",,", "abc", "$a,xyz", "g".repeat(64), (1..9).joinToString(",") { "%064x".format(it) })) {
            assertEquals(bad.toString(), FailureKind.VALIDATION, (SignerTrust.parseList(bad) as Outcome.Failure).failure.kind)
        }
        assertTrue(SignerTrust.parseList((1..8).joinToString(",") { "%064x".format(it) }) is Outcome.Success)
    }

    @Test
    fun verificationReportPassesOnlyWhenEveryCheckPasses() {
        assertEquals(false, VerificationReport(emptyList()).passed)
        assertEquals(true, VerificationReport(listOf(VerificationCheck("hash", true), VerificationCheck("size", true))).passed)
        val failing = VerificationReport(listOf(VerificationCheck("hash", true), VerificationCheck("signer", false)))
        assertEquals(false, failing.passed)
        assertEquals("signer", failing.firstFailure)
    }

    // UpdatePolicy
    private fun candidate(code: Int = 10_001, pkg: String = "com.moltrax.relaytrax", minSdk: Int = 29) =
        ReleaseCandidate(manifest(versionCode = code, pkg = pkg, minSdk = minSdk), "https://github.com/x")

    private val installed = InstalledIdentity("com.moltrax.relaytrax", 10_000, setOf(hash))

    @Test
    fun aStrictlyNewerCompatibleReleaseIsAvailable() {
        assertEquals(UpdateDecision.Available(candidate()), UpdatePolicy.evaluate(installed, candidate(), 29))
        assertEquals(UpdateDecision.Available(candidate(minSdk = 34)), UpdatePolicy.evaluate(installed, candidate(minSdk = 34), 34))
    }

    @Test
    fun theSameVersionIsUpToDateAndAnOlderOneIsNeverOffered() {
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.evaluate(installed, candidate(code = 10_000), 34))
        assertEquals(UpdateDecision.Blocked(UpdateBlockReason.NOT_NEWER), UpdatePolicy.evaluate(installed, candidate(code = 9_999), 34))
    }

    @Test
    fun anotherPackageAndATooHighMinSdkAreBlocked() {
        assertEquals(UpdateDecision.Blocked(UpdateBlockReason.PACKAGE_MISMATCH), UpdatePolicy.evaluate(installed, candidate(pkg = "com.other.app"), 34))
        assertEquals(UpdateDecision.Blocked(UpdateBlockReason.MIN_SDK_TOO_HIGH), UpdatePolicy.evaluate(installed, candidate(minSdk = 35), 34))
    }
}
