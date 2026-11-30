package com.moltrax.relaytrax.domain.diagnostics

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticSanitizerTest {

    private fun clean(text: String) = DiagnosticSanitizer.sanitizeText(text)

    @Test
    fun theCodeIsTheLowerCaseFailureKindAndAPlainMessagePassesThrough() {
        val diagnostic = DiagnosticSanitizer.sanitize(Failure(FailureKind.RATE_LIMIT, "Telegram asked us to wait"))
        assertEquals("rate_limit", diagnostic.code)
        assertEquals("Telegram asked us to wait", diagnostic.message)
    }

    @Test
    fun botTokensLinksAddressesAndLongNumbersAreRemoved() {
        val dirty = "bad 123456789:" + "AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsaw9 at https://api.telegram.org/bot1/x " +
            "for a@b.example chat -1001234567890 phone +1 (555) 010-9999 code 482913"
        val result = clean(dirty)
        for (secret in listOf("AAHdq", "api.telegram", "a@b", "1001234567890", "555", "482913")) {
            assertFalse(secret, result.contains(secret))
        }
        assertTrue(result.contains("[removed]"))
    }

    @Test
    fun longOpaqueStringsThatCouldBeSecretsAreRemoved() {
        val key = "abcdefghijklmnopqrstuvwxyz0123456789ABCD"
        assertFalse(clean("key $key leaked").contains(key))
    }

    @Test
    fun charactersOutsideTheAllowListBecomeSpacesAndControlsNeverSurvive() {
        val result = clean("line one\nline\ttwo \u0007 <script>é‮")
        assertTrue(result.all(DiagnosticSanitizer::isAllowed))
        assertFalse(result.contains("<"))
        assertFalse(result.contains("\n"))
    }

    @Test
    fun theMessageIsBoundedAndNeverEmpty() {
        assertEquals(256, clean("word ".repeat(200)).length.coerceAtMost(256))
        assertTrue(clean("word ".repeat(200)).length <= 256)
        assertEquals("No details available", clean("<>\u0007"))
        assertEquals("No details available", clean("   "))
    }

    @Test
    fun everyFailureKindProducesAValidDiagnostic() {
        for (kind in FailureKind.entries) {
            val diagnostic = DiagnosticSanitizer.sanitize(Failure(kind, "Something failed"))
            assertTrue(diagnostic.code.length in 1..SafeDiagnostic.MAX_CODE)
        }
    }

    @Test
    fun theTypeItselfRefusesUnsafeValues() {
        for (bad in listOf("", "Upper", "has space", "x".repeat(65))) {
            assertTrue(bad, runCatching { SafeDiagnostic(bad, "ok") }.isFailure)
        }
        assertTrue(runCatching { SafeDiagnostic("ok", "") }.isFailure)
        assertTrue(runCatching { SafeDiagnostic("ok", "x".repeat(257)) }.isFailure)
        assertTrue(runCatching { SafeDiagnostic("ok", "<b>") }.isFailure)
    }
}
