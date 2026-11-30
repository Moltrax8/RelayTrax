package com.moltrax.relaytrax.domain.sms

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderKindHint
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderNormalizerTest {

    private fun normalize(raw: String, hint: SenderKindHint = SenderKindHint.AUTO, region: String? = null) =
        SenderNormalizer.normalize(SenderInput(raw, hint), region)

    private fun key(outcome: Outcome<SenderKey>) = (outcome as Outcome.Success).value
    private fun failure(outcome: Outcome<SenderKey>) = (outcome as Outcome.Failure).failure

    @Test
    fun aGlobalNumberBecomesExactE164WithoutARegion() {
        val result = key(normalize("+44 20 7183 8750"))
        assertEquals(SenderKeyKind.E164, result.kind)
        assertEquals("+442071838750", result.canonical)
        assertEquals("GB", result.region)

        assertEquals("+14155552671", key(normalize("+1 (415) 555-2671")).canonical)
    }

    @Test
    fun aLocalNumberNeedsARegionAndUsesIt() {
        val local = key(normalize("020 7183 8750", region = "GB"))
        assertEquals("+442071838750", local.canonical)
        val missingRegion = failure(normalize("020 7183 8750"))
        assertEquals(SenderNormalizer.AMBIGUOUS_REGION, missingRegion.safeMessage)
    }

    @Test
    fun theSameLocalNumberIsDifferentUnderADifferentRegion() {
        val gb = key(normalize("07911 123456", region = "GB")).canonical
        val us = normalize("07911 123456", region = "US")
        assertEquals("+447911123456", gb)
        assertTrue(us is Outcome.Failure)
    }

    @Test
    fun invalidAndMalformedPhonesAreRejectedWithoutEchoingTheInput() {
        for (bad in listOf("+1234", "+", "++442071838750", "+44 20 71x3 8750", "+44-20-7183-8750 ext 5")) {
            val result = normalize(bad, SenderKindHint.PHONE)
            assertEquals(FailureKind.VALIDATION, failure(result).kind)
            assertTrue(!failure(result).safeMessage.contains("7183"))
        }
        assertTrue(normalize("+BANK") is Outcome.Failure)
        assertTrue(normalize("AB+CD") is Outcome.Failure)
    }

    @Test
    fun shortCodesAreExactDigitsAndNeedAnExplicitChoice() {
        assertEquals("12345", key(normalize("12345", SenderKindHint.SHORT_CODE)).canonical)
        assertEquals(SenderKeyKind.SHORT_CODE, key(normalize("123", SenderKindHint.SHORT_CODE)).kind)
        assertNull(key(normalize("12345678", SenderKindHint.SHORT_CODE)).region)

        for (bad in listOf("12", "123456789", "12a45", "+12345", " ", "")) {
            assertTrue(SenderNormalizer.shortCode(bad) is Outcome.Failure)
        }
    }

    @Test
    fun aShortDigitStringIsAmbiguousUnderAutoBecauseItCouldBeEither() {
        for (digits in listOf("123", "12345", "12345678")) {
            assertEquals(SenderNormalizer.AMBIGUOUS_KIND, failure(normalize(digits)).safeMessage)
        }
        val longLocal = key(normalize("02071838750", region = "GB"))
        assertEquals("+442071838750", longLocal.canonical)
    }

    @Test
    fun alphanumericSendersAreNormalizedDeterministically() {
        assertEquals("BANK OF X", key(normalize("  bank   of  x ")).canonical)
        assertEquals("MY-BANK_1.0", key(normalize("My-Bank_1.0")).canonical)
        assertEquals(SenderKeyKind.ALPHANUMERIC, key(normalize("Bank")).kind)
        assertNull(key(normalize("Bank")).region)
    }

    @Test
    fun unicodeIsFoldedWithNfkcAndCaseUsesTheRootLocale() {
        assertEquals("BANK", key(normalize("Ｂａｎｋ")).canonical)
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("INFO", key(normalize("info")).canonical)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun alphanumericLimitsAndForbiddenCharactersAreEnforced() {
        assertTrue(SenderNormalizer.alphanumeric("A".repeat(32)) is Outcome.Success)
        assertTrue(SenderNormalizer.alphanumeric("A".repeat(33)) is Outcome.Failure)
        for (bad in listOf("", "   ", "Bank!", "Bank\u0007", "Ba\nnk", "Bank😀", "Bank@x", "Bank/x")) {
            assertTrue(SenderNormalizer.alphanumeric(bad) is Outcome.Failure)
        }
    }

    @Test
    fun theSameValueUnderDifferentKindsNeverCollides() {
        val shortCode = key(normalize("12345", SenderKindHint.SHORT_CODE))
        val alnum = key(normalize("ABC12"))
        assertTrue(shortCode != alnum)
        assertEquals(SenderKeyKind.SHORT_CODE, shortCode.kind)
    }
}
