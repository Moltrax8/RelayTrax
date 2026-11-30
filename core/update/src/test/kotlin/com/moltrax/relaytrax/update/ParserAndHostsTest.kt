package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun manifestJson(
    schema: String = "1",
    packageName: String = "\"com.moltrax.relaytrax\"",
    versionCode: String = "10000",
    versionName: String = "\"1.0.0\"",
    minSdk: String = "29",
    assetName: String = "\"relaytrax-1.0.0.apk\"",
    sizeBytes: String = "1024",
    sha256: String = "\"${"a".repeat(64)}\"",
    releasedAt: String = "\"2026-11-29T12:00:00Z\"",
    changelog: String = "\"Fixes.\"",
    extra: String = "",
): String = """{"schema":$schema,"packageName":$packageName,"versionCode":$versionCode,"versionName":$versionName,""" +
    """"minSdk":$minSdk,"assetName":$assetName,"sizeBytes":$sizeBytes,"sha256":$sha256,"releasedAt":$releasedAt,""" +
    """"changelog":$changelog$extra}"""

class ReleaseManifestParserTest {

    private fun parse(text: String) = ReleaseManifestParser.parse(text.toByteArray())
    private fun rejected(text: String) = parse(text).let {
        it is Outcome.Failure && it.failure.kind == FailureKind.VERIFICATION
    }

    @Test
    fun aValidManifestIsParsedExactly() {
        val manifest = (parse(manifestJson()) as Outcome.Success).value
        assertEquals("com.moltrax.relaytrax", manifest.packageName)
        assertEquals(10_000, manifest.versionCode)
        assertEquals("1.0.0", manifest.versionName)
        assertEquals(29, manifest.minSdk)
        assertEquals("relaytrax-1.0.0.apk", manifest.assetName)
        assertEquals(1_024L, manifest.sizeBytes)
        assertEquals("2026-11-29T12:00:00Z", manifest.releasedAt.toString())
    }

    @Test
    fun anUnknownTopLevelFieldIsRejected() {
        assertTrue(rejected(manifestJson(extra = ""","downloadUrl":"https://evil.example/x.apk"""")))
        assertTrue(rejected(manifestJson(extra = ""","note":1""")))
    }

    @Test
    fun aMissingRequiredFieldIsRejected() {
        for (field in listOf("schema", "packageName", "versionCode", "versionName", "minSdk", "assetName", "sizeBytes", "sha256", "releasedAt", "changelog")) {
            val without = manifestJson().replace(Regex(""""$field":("[^"]*"|[0-9]+),?"""), "").replace(",}", "}")
            assertTrue(field, rejected(without))
        }
    }

    @Test
    fun wrongTypesAreRejectedIncludingNumbersWrittenAsStrings() {
        assertTrue(rejected(manifestJson(schema = "\"1\"")))
        assertTrue(rejected(manifestJson(versionCode = "\"10000\"")))
        assertTrue(rejected(manifestJson(minSdk = "29.5")))
        assertTrue(rejected(manifestJson(sizeBytes = "\"1024\"")))
        assertTrue(rejected(manifestJson(versionCode = "null")))
        assertTrue(rejected(manifestJson(packageName = "7")))
        assertTrue(rejected(manifestJson(changelog = "[\"a\"]")))
        assertTrue(rejected(manifestJson(versionCode = "10000.0")))
    }

    @Test
    fun everyValueRuleOfTheManifestIsEnforcedThroughTheParser() {
        assertTrue(rejected(manifestJson(schema = "2")))
        assertTrue(rejected(manifestJson(packageName = "\"nodots\"")))
        assertTrue(rejected(manifestJson(versionCode = "0")))
        assertTrue(rejected(manifestJson(minSdk = "28")))
        assertTrue(rejected(manifestJson(assetName = "\"../evil.apk\"")))
        assertTrue(rejected(manifestJson(sizeBytes = "0")))
        assertTrue(rejected(manifestJson(sizeBytes = "${150L * 1024 * 1024 + 1}")))
        assertTrue(rejected(manifestJson(sha256 = "\"${"A".repeat(64)}\"")))
        assertTrue(rejected(manifestJson(releasedAt = "\"yesterday\"")))
        assertTrue(rejected(manifestJson(releasedAt = "\"2026-11-29\"")))
        assertTrue(rejected(manifestJson(changelog = "\"\"")))
        assertTrue(rejected(manifestJson(changelog = "\"bad\\u0007\"")))
    }

    @Test
    fun malformedOversizedAndNonObjectInputIsRejected() {
        assertTrue(rejected(""))
        assertTrue(rejected("not json"))
        assertTrue(rejected("[]"))
        assertTrue(rejected("\"text\""))
        assertTrue(rejected(manifestJson() + "garbage"))
        assertTrue(rejected(manifestJson().dropLast(1)))
        assertTrue(rejected(manifestJson(changelog = "\"" + "x".repeat(70_000) + "\"")))
        assertTrue(ReleaseManifestParser.parse(ByteArray(0)) is Outcome.Failure)
    }

    @Test
    fun theFailureMessageNeverEchoesTheInput() {
        val failure = (parse(manifestJson(packageName = "\"secret.marker.zzz\"", schema = "9")) as Outcome.Failure).failure
        assertFalse(failure.safeMessage.contains("secret"))
    }
}

class UpdateHostsTest {

    @Test
    fun onlyHttpsOnTheFourGitHubHostsIsAllowed() {
        for (host in listOf("api.github.com", "github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")) {
            assertTrue(host, UpdateHosts.isAllowed("https://$host/x"))
        }
        assertFalse(UpdateHosts.isAllowed("http://github.com/x"))
        assertFalse(UpdateHosts.isAllowed("https://evil.example/x"))
        assertFalse(UpdateHosts.isAllowed("https://github.com.evil.example/x"))
        assertFalse(UpdateHosts.isAllowed("https://evilgithub.com/x"))
        assertFalse(UpdateHosts.isAllowed("https://github.com@evil.example/x"))
        assertFalse(UpdateHosts.isAllowed("https://user:pass@github.com/x"))
        assertFalse(UpdateHosts.isAllowed("https://github.com:8443/x"))
        assertFalse(UpdateHosts.isAllowed("ftp://github.com/x"))
        assertFalse(UpdateHosts.isAllowed("not a url"))
        assertFalse(UpdateHosts.isAllowed(""))
    }

    @Test
    fun aRedirectIsResolvedAgainstTheCurrentAddressAndCheckedAgain() {
        val base = "https://github.com/Moltrax8/RelayTrax/releases/download/v1/a.apk"
        assertEquals(
            "https://objects.githubusercontent.com/path?x=1",
            UpdateHosts.resolveRedirect(base, "https://objects.githubusercontent.com/path?x=1"),
        )
        assertEquals("https://github.com/other", UpdateHosts.resolveRedirect(base, "/other"))
        assertNull(UpdateHosts.resolveRedirect(base, "https://evil.example/a.apk"))
        assertNull(UpdateHosts.resolveRedirect(base, "http://github.com/a.apk"))
        assertNull(UpdateHosts.resolveRedirect(base, "//evil.example/a.apk"))
        assertNull(UpdateHosts.resolveRedirect(base, "javascript:alert(1)"))
        assertNull(UpdateHosts.resolveRedirect(base, "::"))
    }

    @Test
    fun theRedirectBudgetIsFive() {
        assertEquals(5, UpdateHosts.MAX_REDIRECTS)
    }
}
