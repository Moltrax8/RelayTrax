package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseCandidate
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ReleaseSource
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Looks up the newest stable release of one fixed repository, with no credentials.
 *
 * Drafts and prereleases are ignored and tags are never compared. The release must carry exactly one
 * manifest asset and exactly one APK asset with the manifest's name, and the download address is the
 * GitHub asset address under this repository, never a URL taken from the manifest. A private
 * repository answers 403 or 404, which is reported as "updates unavailable".
 */
class GitHubReleaseSource(
    private val http: UpdateHttp,
    private val clock: Clock,
    private val owner: String = "Moltrax8",
    private val repo: String = "RelayTrax",
    private val cacheTtl: Duration = Duration.ofMinutes(Limits.UPDATE_CHECK_CACHE_MINUTES),
) : ReleaseSource {

    private var cachedAt: Instant? = null
    private var cached: ReleaseCandidate? = null

    override suspend fun fetchStable(force: Boolean): Outcome<ReleaseCandidate?> {
        val at = cachedAt
        if (!force && at != null && Duration.between(at, clock.now()) < cacheTtl) return Outcome.Success(cached)
        return try {
            val result = lookup()
            if (result is Outcome.Success) {
                cachedAt = clock.now()
                cached = result.value
            }
            result
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: TooLargeException) {
            fail(FailureKind.VERIFICATION, "The release information was too large")
        } catch (error: RedirectNotAllowedException) {
            fail(FailureKind.VERIFICATION, "The release was not served from GitHub")
        } catch (error: IOException) {
            fail(FailureKind.TRANSIENT_NETWORK, "Updates could not be checked right now")
        }
    }

    private suspend fun lookup(): Outcome<ReleaseCandidate?> {
        val list = http.getBytes(
            "https://api.github.com/repos/$owner/$repo/releases?per_page=20",
            "application/vnd.github+json",
            Limits.MAX_GITHUB_RESPONSE_BYTES,
        )
        when (list.status) {
            200 -> Unit
            403, 404 -> return fail(FailureKind.NOT_FOUND, "Updates are unavailable")
            in 500..599 -> return fail(FailureKind.TRANSIENT_NETWORK, "Updates could not be checked right now")
            else -> return fail(FailureKind.VERIFICATION, "Unexpected reply from GitHub")
        }
        val releases = try {
            Json.parseToJsonElement(String(list.body, Charsets.UTF_8)) as? JsonArray
        } catch (error: Exception) {
            null
        } ?: return fail(FailureKind.VERIFICATION, "Unexpected reply from GitHub")

        val stable = releases.filterIsInstance<JsonObject>().firstOrNull { it.flag("draft") == false && it.flag("prerelease") == false }
            ?: return Outcome.Success(null)

        val assets = (stable["assets"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        val manifestAsset = assets.singleOrNull { it.text("name") == MANIFEST_ASSET }
            ?: return fail(FailureKind.VERIFICATION, "The release has no single release manifest")
        val manifestUrl = manifestAsset.text("browser_download_url")
        if (manifestUrl == null || !isThisRepository(manifestUrl)) {
            return fail(FailureKind.VERIFICATION, "The release manifest is not from this repository")
        }

        val manifestResponse = http.getBytes(manifestUrl, "application/json", Limits.MAX_RELEASE_MANIFEST_BYTES)
        if (manifestResponse.status != 200) return fail(FailureKind.VERIFICATION, "The release manifest could not be read")
        val manifest = when (val parsed = ReleaseManifestParser.parse(manifestResponse.body)) {
            is Outcome.Failure -> return parsed
            is Outcome.Success -> parsed.value
        }

        val apk = assets.singleOrNull { it.text("name") == manifest.assetName }
            ?: return fail(FailureKind.VERIFICATION, "The release does not contain exactly one matching APK")
        val apkUrl = apk.text("browser_download_url")
        if (apkUrl == null || !isThisRepository(apkUrl)) {
            return fail(FailureKind.VERIFICATION, "The APK is not from this repository")
        }
        apk.number("size")?.let { size ->
            if (size != manifest.sizeBytes) return fail(FailureKind.VERIFICATION, "The APK size does not match the manifest")
        }
        return Outcome.Success(ReleaseCandidate(manifest, apkUrl))
    }

    /** An asset address must be an allowed HTTPS address under this exact repository's downloads. */
    private fun isThisRepository(url: String): Boolean =
        UpdateHosts.isAllowed(url) && url.startsWith("https://github.com/$owner/$repo/releases/download/")

    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.number(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun fail(kind: FailureKind, message: String): Outcome.Failure = Outcome.Failure(Failure(kind, message))

    companion object {
        const val MANIFEST_ASSET: String = "relaytrax-release.json"
    }
}
