package com.moltrax.relaytrax.platform

/**
 * Extracts a MIUI label from public build strings.
 *
 * Documented pattern: `MIUI`, optional `V`, then two to four dot-separated numeric
 * components, for example `MIUI 12.0.3` or `MIUI V12.0.3.0`. Matching is case-insensitive
 * and requires a word boundary before `MIUI`. A vendor build string such as
 * `12.0.3.0.QJWMIXM` contains no `MIUI` token and therefore yields `null`.
 */
object MiuiLabel {

    private val pattern = Regex("""(?i)\bMIUI[\s-]*V?(\d+(?:\.\d+){1,3})\b""")

    fun fromBuildStrings(vararg candidates: String?): String? {
        for (candidate in candidates) {
            if (candidate.isNullOrBlank()) continue
            val match = pattern.find(candidate) ?: continue
            val version = match.groupValues[1]
            return "MIUI $version"
        }
        return null
    }
}
