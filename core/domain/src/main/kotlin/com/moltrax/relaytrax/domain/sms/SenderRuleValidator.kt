package com.moltrax.relaytrax.domain.sms

import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.SenderRuleDraft
import com.moltrax.relaytrax.domain.Validation
import com.moltrax.relaytrax.domain.ports.IdFactory
import java.time.Instant

/**
 * Turns an editor draft into a rule, or says why not.
 *
 * Create (null id) allocates a new [RuleId]; edit (non-null id) keeps the row id and
 * `createdAt`. `enabledAt` is set on each disabled-to-enabled change, kept while the rule stays
 * enabled, and is null while it is disabled.
 */
object SenderRuleValidator {

    private val simScopePattern = Regex("^[1-9][0-9]{0,9}$")

    fun validate(
        draft: SenderRuleDraft,
        existing: List<SenderRule>,
        region: String?,
        now: Instant,
        ids: IdFactory,
    ): Outcome<SenderRule> {
        val label = draft.label.trim().replace(Regex("\\s+"), " ")
        if (label.isEmpty() || label.length > Limits.RULE_LABEL_MAX || Validation.hasControlCharacters(label)) {
            return fail(FailureKind.VALIDATION, "Enter a label of 1 to 64 characters")
        }
        if (draft.simScope != "*" && !simScopePattern.matches(draft.simScope)) {
            return fail(FailureKind.VALIDATION, "SIM scope must be * or a subscription number")
        }

        val key = when (val normalized = SenderNormalizer.normalize(draft.sender, region)) {
            is Outcome.Failure -> return normalized
            is Outcome.Success -> normalized.value
        }

        val previous = draft.id?.let { id -> existing.firstOrNull { it.id == id } }
        if (draft.id != null && previous == null) return fail(FailureKind.NOT_FOUND, "That rule no longer exists")

        if (previous == null && existing.size >= Limits.MAX_SMS_RULES) {
            return fail(FailureKind.VALIDATION, "The rule limit has been reached")
        }
        val duplicate = existing.any {
            it.id != draft.id && it.key.kind == key.kind && it.key.canonical == key.canonical && it.simScope == draft.simScope
        }
        if (duplicate) return fail(FailureKind.CONFLICT, "A rule already exists for this sender and SIM")

        val enabledAt = when {
            !draft.enabled -> null
            previous?.enabled == true -> previous.enabledAt ?: now
            else -> now
        }
        return Outcome.Success(
            SenderRule(
                id = previous?.id ?: RuleId(ids.next()),
                key = key,
                label = label,
                enabled = draft.enabled,
                simScope = draft.simScope,
                enabledAt = enabledAt,
                createdAt = previous?.createdAt ?: now,
                updatedAt = now,
            ),
        )
    }

    private fun fail(kind: FailureKind, message: String): Outcome.Failure =
        Outcome.Failure(Failure(kind, message))
}
