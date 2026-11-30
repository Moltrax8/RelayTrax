package com.moltrax.relaytrax.domain.sms

import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKindHint
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.SenderRuleDraft
import com.moltrax.relaytrax.domain.testing.SequenceIdFactory
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderRuleValidatorTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val t1 = Instant.parse("2026-01-02T00:00:00Z")
    private val ids = SequenceIdFactory("rule")

    private fun draft(
        raw: String = "Bank",
        label: String = "My bank",
        scope: String = "*",
        enabled: Boolean = true,
        id: RuleId? = null,
        hint: SenderKindHint = SenderKindHint.AUTO,
    ) = SenderRuleDraft(id, SenderInput(raw, hint), label, scope, enabled)

    private fun validate(draft: SenderRuleDraft, existing: List<SenderRule> = emptyList(), now: Instant = t0) =
        SenderRuleValidator.validate(draft, existing, "GB", now, ids)

    private fun rule(outcome: Outcome<SenderRule>) = (outcome as Outcome.Success).value
    private fun kind(outcome: Outcome<SenderRule>) = (outcome as Outcome.Failure).failure.kind

    @Test
    fun createAllocatesAnIdAndStampsEnabledAt() {
        val created = rule(validate(draft()))
        assertEquals("BANK", created.key.canonical)
        assertEquals("My bank", created.label)
        assertEquals(t0, created.enabledAt)
        assertEquals(t0, created.createdAt)
        assertTrue(created.id.value.isNotBlank())
    }

    @Test
    fun aDisabledRuleHasNoEnabledAt() {
        assertNull(rule(validate(draft(enabled = false))).enabledAt)
    }

    @Test
    fun editKeepsTheIdAndCreatedAtAndKeepsEnabledAtWhileStillEnabled() {
        val original = rule(validate(draft()))
        val edited = rule(validate(draft(id = original.id, label = "Renamed"), listOf(original), now = t1))
        assertEquals(original.id, edited.id)
        assertEquals(original.createdAt, edited.createdAt)
        assertEquals(original.enabledAt, edited.enabledAt)
        assertEquals(t1, edited.updatedAt)
        assertEquals("Renamed", edited.label)
    }

    @Test
    fun enabledAtResetsOnEachFalseToTrueTransitionAndClearsWhenDisabled() {
        val enabled = rule(validate(draft()))
        val off = rule(validate(draft(id = enabled.id, enabled = false), listOf(enabled), now = t1))
        assertNull(off.enabledAt)

        val later = Instant.parse("2026-02-01T00:00:00Z")
        val on = rule(validate(draft(id = enabled.id, enabled = true), listOf(off), now = later))
        assertEquals(later, on.enabledAt)
    }

    @Test
    fun aDuplicateOfTheSameSenderAndScopeIsAConflictButOtherScopesAreFine() {
        val first = rule(validate(draft(raw = "+442071838750", scope = "1")))
        val sameAgain = validate(draft(raw = "020 7183 8750", scope = "1"), listOf(first))
        assertEquals(FailureKind.CONFLICT, kind(sameAgain))
        assertTrue(validate(draft(raw = "+442071838750", scope = "2"), listOf(first)) is Outcome.Success)
        assertTrue(validate(draft(raw = "+442071838750", scope = "*"), listOf(first)) is Outcome.Success)
    }

    @Test
    fun editingARuleDoesNotConflictWithItself() {
        val first = rule(validate(draft()))
        assertTrue(validate(draft(id = first.id, label = "Same sender"), listOf(first)) is Outcome.Success)
    }

    @Test
    fun editingAnUnknownRuleIsNotFound() {
        assertEquals(FailureKind.NOT_FOUND, kind(validate(draft(id = RuleId("ghost")))))
    }

    @Test
    fun simScopeMustBeStarOrACanonicalSubscriptionId() {
        for (good in listOf("*", "1", "42", "1234567890")) {
            assertTrue(validate(draft(scope = good)) is Outcome.Success)
        }
        for (bad in listOf("0", "01", "abc", "12345678901", "-1", "1.5")) {
            val result = runCatching { validate(draft(scope = bad)) }.getOrNull()
            assertTrue(result == null || result is Outcome.Failure)
        }
    }

    @Test
    fun labelsAreTrimmedCollapsedAndBounded() {
        assertEquals("a b", rule(validate(draft(label = "  a   b  "))).label)
        assertEquals(FailureKind.VALIDATION, kind(validate(draft(label = "   "))))
        assertTrue(validate(draft(label = "x".repeat(64))) is Outcome.Success)
    }

    @Test
    fun theFiveHundredRuleLimitStopsANewRuleButNotAnEdit() {
        val existing = (1..Limits.MAX_SMS_RULES).map {
            rule(validate(draft(raw = "S$it", label = "Rule $it")))
        }
        assertEquals(FailureKind.VALIDATION, kind(validate(draft(raw = "NEWONE"), existing)))
        assertTrue(validate(draft(id = existing.first().id, raw = "S1", label = "Edited"), existing) is Outcome.Success)
    }

    @Test
    fun anAmbiguousOrInvalidSenderIsRejected() {
        assertEquals(FailureKind.VALIDATION, kind(validate(draft(raw = "12345"))))
        assertEquals(FailureKind.VALIDATION, kind(validate(draft(raw = "+12"))))
        assertEquals(FailureKind.VALIDATION, kind(validate(draft(raw = "Bank!"))))
    }
}
