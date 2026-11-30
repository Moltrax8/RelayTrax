package com.moltrax.relaytrax.domain.diagnostics

import com.moltrax.relaytrax.domain.Failure

/** A diagnostic that is safe to display or export: a short code and a bounded, allow-listed message. */
data class SafeDiagnostic(val code: String, val message: String) {
    init {
        require(code.length in 1..MAX_CODE) { "code must contain 1..$MAX_CODE characters" }
        require(message.length in 1..MAX_MESSAGE) { "message must contain 1..$MAX_MESSAGE characters" }
        require(code.all { it in 'a'..'z' || it == '_' }) { "code must be lower-case letters and underscores" }
        require(message.all(DiagnosticSanitizer::isAllowed)) { "message contains characters outside the allow-list" }
    }

    companion object {
        const val MAX_CODE = 64
        const val MAX_MESSAGE = 256
    }
}

/**
 * Turns a failure into something safe to show or share.
 *
 * Only the failure kind and a redacted, allow-listed message survive. Anything that looks like a bot
 * token, an address, a link or a long number (phone, chat id, one-time code) is replaced, and every
 * character outside the allow-list becomes a space. Raw exception text never passes through here.
 */
object DiagnosticSanitizer {

    private const val REDACTED = "[removed]"
    private const val FALLBACK = "No details available"

    private val tokenLike = Regex("\\b\\d{5,}:[A-Za-z0-9_-]{16,}")
    private val link = Regex("(?i)\\b[a-z][a-z0-9+.-]*://\\S+")
    private val email = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
    private val longNumber = Regex("[+]?\\d[\\d\\s().-]{4,}\\d")
    private val longSecret = Regex("[A-Za-z0-9_-]{32,}")

    fun isAllowed(character: Char): Boolean =
        character in 'a'..'z' || character in 'A'..'Z' || character in '0'..'9' || character in " .,:;-_()/%'[]"

    fun sanitize(failure: Failure): SafeDiagnostic =
        SafeDiagnostic(failure.kind.name.lowercase(), sanitizeText(failure.safeMessage))

    fun sanitizeText(raw: String): String {
        val redacted = raw
            .replace(tokenLike, REDACTED)
            .replace(link, REDACTED)
            .replace(email, REDACTED)
            .replace(longNumber, REDACTED)
            .replace(longSecret, REDACTED)
        val allowed = redacted.map { if (isAllowed(it)) it else ' ' }.joinToString("")
        val tidy = allowed.replace(Regex(" {2,}"), " ").trim().take(SafeDiagnostic.MAX_MESSAGE).trim()
        return tidy.ifEmpty { FALLBACK }
    }
}
