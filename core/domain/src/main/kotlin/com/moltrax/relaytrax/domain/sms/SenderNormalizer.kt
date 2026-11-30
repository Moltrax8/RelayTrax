package com.moltrax.relaytrax.domain.sms

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKey
import com.moltrax.relaytrax.domain.SenderKeyKind
import com.moltrax.relaytrax.domain.SenderKindHint
import com.moltrax.relaytrax.domain.Validation
import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.text.Normalizer
import java.util.Locale

/**
 * Turns a raw sender into an exact key.
 *
 * Three kinds only: a validated E.164 phone number, an exact short code, or a documented
 * alphanumeric sender id. There is no suffix, prefix or fuzzy matching, and a digits-only
 * 3-8 character value is never guessed: the caller must say whether it is a phone number or
 * a short code. Failure messages never echo the input.
 */
object SenderNormalizer {

    private val phoneUtil: PhoneNumberUtil = PhoneNumberUtil.getInstance()
    private val phoneSeparators = setOf(' ', '-', '(', ')', '.', '/')

    fun normalize(input: SenderInput, region: String?): Outcome<SenderKey> = when (input.kindHint) {
        SenderKindHint.PHONE -> phone(input.raw, region)
        SenderKindHint.SHORT_CODE -> shortCode(input.raw)
        SenderKindHint.AUTO -> auto(input.raw, region)
    }

    /** Alphanumeric normalization, used directly when a rule is an alphanumeric sender. */
    fun alphanumeric(raw: String): Outcome<SenderKey> {
        // Checked before whitespace is collapsed, so a newline or tab can never become a space.
        if (Validation.hasControlCharacters(raw)) return invalid()
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .trim()
            .uppercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
        if (normalized.isEmpty() || Validation.hasControlCharacters(normalized)) return invalid()
        if (normalized.codePointCount(0, normalized.length) !in 1..32) return invalid()
        val allowed = normalized.codePoints().allMatch { cp ->
            Character.isLetterOrDigit(cp) || cp == ' '.code || cp == '.'.code || cp == '_'.code || cp == '-'.code
        }
        if (!allowed) return invalid()
        return Outcome.Success(SenderKey(SenderKeyKind.ALPHANUMERIC, normalized, null))
    }

    fun shortCode(raw: String): Outcome<SenderKey> {
        val trimmed = raw.trim()
        if (trimmed.length !in 3..8 || !trimmed.all { it in '0'..'9' }) return invalid()
        return Outcome.Success(SenderKey(SenderKeyKind.SHORT_CODE, trimmed, null))
    }

    fun phone(raw: String, region: String?): Outcome<SenderKey> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return invalid()
        if (!trimmed.all { it in '0'..'9' || it == '+' || it in phoneSeparators }) return invalid()
        val global = trimmed.startsWith("+")
        if (trimmed.drop(1).contains('+')) return invalid()
        if (!global && region == null) return Outcome.Failure(Failure(FailureKind.VALIDATION, AMBIGUOUS_REGION))
        val digits = trimmed.filter { it in '0'..'9' || it == '+' }
        return try {
            val parsed = phoneUtil.parse(digits, if (global) null else region)
            if (!phoneUtil.isValidNumber(parsed)) return invalid()
            val canonical = phoneUtil.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
            Outcome.Success(SenderKey(SenderKeyKind.E164, canonical, phoneUtil.getRegionCodeForNumber(parsed)))
        } catch (error: NumberParseException) {
            invalid()
        } catch (error: IllegalArgumentException) {
            invalid()
        }
    }

    private fun auto(raw: String, region: String?): Outcome<SenderKey> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return invalid()
        val hasLetter = trimmed.any { it.isLetter() }
        if (trimmed.startsWith("+")) {
            return if (hasLetter) invalid() else phone(trimmed, region)
        }
        if (hasLetter) {
            return if (trimmed.contains('+')) invalid() else alphanumeric(trimmed)
        }
        val digitsOnly = trimmed.filter { it in '0'..'9' }
        // A short digit string could be a short code or a local number: refuse to guess.
        if (trimmed.all { it in '0'..'9' } && digitsOnly.length in 3..8) {
            return Outcome.Failure(Failure(FailureKind.VALIDATION, AMBIGUOUS_KIND))
        }
        return if (digitsOnly.isEmpty()) alphanumeric(trimmed) else phone(trimmed, region)
    }

    private fun invalid(): Outcome.Failure =
        Outcome.Failure(Failure(FailureKind.VALIDATION, "That is not a valid sender"))

    const val AMBIGUOUS_KIND: String = "Choose whether this is a phone number or a short code"
    const val AMBIGUOUS_REGION: String = "Set a phone region or use the + international form"
}
