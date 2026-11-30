package com.moltrax.relaytrax.update

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.ReleaseManifest
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Strict parser for `relaytrax-release.json`. Required fields, exact JSON types, no unknown
 * top-level fields, and every value checked by [ReleaseManifest] itself. Anything unexpected is a
 * rejection; it never guesses or repairs.
 */
object ReleaseManifestParser {

    private val fields = setOf(
        "schema", "packageName", "versionCode", "versionName", "minSdk",
        "assetName", "sizeBytes", "sha256", "releasedAt", "changelog",
    )

    fun parse(bytes: ByteArray): Outcome<ReleaseManifest> {
        if (bytes.isEmpty() || bytes.size > Limits.MAX_RELEASE_MANIFEST_BYTES) return rejected()
        val root = try {
            Json.parseToJsonElement(String(bytes, Charsets.UTF_8)) as? JsonObject
        } catch (error: Exception) {
            null
        } ?: return rejected()

        if (root.keys != fields) return rejected()
        return try {
            Outcome.Success(
                ReleaseManifest(
                    schema = root.number("schema")?.intOrNull ?: return rejected(),
                    packageName = root.text("packageName") ?: return rejected(),
                    versionCode = root.number("versionCode")?.intOrNull ?: return rejected(),
                    versionName = root.text("versionName") ?: return rejected(),
                    minSdk = root.number("minSdk")?.intOrNull ?: return rejected(),
                    assetName = root.text("assetName") ?: return rejected(),
                    sizeBytes = root.number("sizeBytes")?.longOrNull ?: return rejected(),
                    sha256 = root.text("sha256") ?: return rejected(),
                    releasedAt = Instant.parse(root.text("releasedAt") ?: return rejected()),
                    changelog = root.text("changelog") ?: return rejected(),
                ),
            )
        } catch (error: IllegalArgumentException) {
            rejected()
        } catch (error: java.time.format.DateTimeParseException) {
            rejected()
        }
    }

    /** A JSON number only; a number written as a string is not accepted. */
    private fun JsonObject.number(key: String): JsonPrimitive? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString && it.contentOrNull != null && it.contentOrNull != "null" }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun rejected(): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.VERIFICATION, "The release information is not valid"))
}
