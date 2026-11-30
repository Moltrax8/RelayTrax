package com.moltrax.relaytrax.feature.rules

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.RuleId
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.SenderInput
import com.moltrax.relaytrax.domain.SenderKindHint
import com.moltrax.relaytrax.domain.SenderRule
import com.moltrax.relaytrax.domain.SenderRuleDraft
import com.moltrax.relaytrax.domain.SmsFields
import com.moltrax.relaytrax.domain.format.NoticeFormatter
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.IdFactory
import com.moltrax.relaytrax.domain.ports.SettingsStore
import com.moltrax.relaytrax.domain.ports.SmsRuleStore
import com.moltrax.relaytrax.domain.sms.SenderNormalizer
import com.moltrax.relaytrax.domain.sms.SenderRuleValidator
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RuleError {
    INVALID_SENDER,
    AMBIGUOUS_KIND,
    AMBIGUOUS_REGION,
    INVALID_LABEL,
    INVALID_SIM_SCOPE,
    DUPLICATE,
    LIMIT,
    NOT_FOUND,
    SAVE_FAILED,
}

data class RuleItem(
    val id: RuleId,
    val label: String,
    val sender: String,
    val simScope: String,
    val enabled: Boolean,
)

data class RulesState(
    val rules: List<RuleItem> = emptyList(),
    val includeSim: Boolean = false,
    val error: RuleError? = null,
)

/** Raw editor fields; turned into a validated draft only when saved. */
data class RuleForm(
    val id: RuleId? = null,
    val sender: String = "",
    val kind: SenderKindHint = SenderKindHint.AUTO,
    val label: String = "",
    val simScope: String = "*",
    val enabled: Boolean = true,
)

/**
 * Rule management. Saving a rule never starts monitoring; validation problems are returned
 * as inline errors and nothing is written when a rule is invalid.
 */
class RulesViewModel(
    private val rules: SmsRuleStore,
    private val settings: SettingsStore,
    private val clock: Clock,
    private val ids: IdFactory,
) : ViewModel() {

    private val _state = MutableStateFlow(RulesState())
    val state: StateFlow<RulesState> = _state.asStateFlow()

    init {
        viewModelScope.launch { refresh() }
    }

    suspend fun refresh() {
        val current = settings.get()
        _state.update {
            it.copy(
                rules = rules.list().map(::item),
                includeSim = current.smsIncludeSim,
            )
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    suspend fun save(form: RuleForm): Outcome<RuleId> {
        val draft = try {
            SenderRuleDraft(form.id, SenderInput(form.sender.trim(), form.kind), form.label, form.simScope, form.enabled)
        } catch (error: IllegalArgumentException) {
            return reject(errorFor(form), FailureKind.VALIDATION)
        }
        val rule = when (
            val validated = SenderRuleValidator.validate(
                draft = draft,
                existing = rules.list(),
                region = settings.get().phoneRegion,
                now = clock.now(),
                ids = ids,
            )
        ) {
            is Outcome.Failure -> return reject(errorFrom(validated.failure.kind, validated.failure.safeMessage), validated.failure.kind)
            is Outcome.Success -> validated.value
        }
        return when (val saved = rules.save(rule)) {
            is Outcome.Failure -> reject(errorFrom(saved.failure.kind, saved.failure.safeMessage), saved.failure.kind)
            is Outcome.Success -> {
                _state.update { it.copy(error = null) }
                refresh()
                saved
            }
        }
    }

    suspend fun setEnabled(id: RuleId, enabled: Boolean) {
        rules.setEnabled(id, enabled)
        refresh()
    }

    suspend fun delete(id: RuleId) {
        rules.delete(id)
        refresh()
    }

    /** Only affects notices built after the change; earlier snapshots are never rewritten. */
    suspend fun setIncludeSim(enabled: Boolean) {
        settings.update { Outcome.Success(it.copy(smsIncludeSim = enabled)) }
        refresh()
    }

    suspend fun previewText(label: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val current = settings.get()
        return sampleText(label, current.smsIncludeSim, current.deviceLabel, current.deviceId, zone)
    }

    private fun item(rule: SenderRule) =
        RuleItem(rule.id, rule.label, rule.key.canonical, rule.simScope, rule.enabled)

    private fun reject(error: RuleError, kind: FailureKind): Outcome.Failure {
        _state.update { it.copy(error = error) }
        return Outcome.Failure(com.moltrax.relaytrax.domain.Failure(kind, "Rule was not saved"))
    }

    private fun errorFor(form: RuleForm): RuleError = when {
        form.label.isBlank() || form.label.length > 64 -> RuleError.INVALID_LABEL
        else -> RuleError.INVALID_SENDER
    }

    private fun errorFrom(kind: FailureKind, message: String): RuleError = when {
        message == SenderNormalizer.AMBIGUOUS_KIND -> RuleError.AMBIGUOUS_KIND
        message == SenderNormalizer.AMBIGUOUS_REGION -> RuleError.AMBIGUOUS_REGION
        kind == FailureKind.CONFLICT -> RuleError.DUPLICATE
        kind == FailureKind.NOT_FOUND -> RuleError.NOT_FOUND
        message.contains("limit", ignoreCase = true) -> RuleError.LIMIT
        message.contains("label", ignoreCase = true) -> RuleError.INVALID_LABEL
        message.contains("SIM", ignoreCase = false) -> RuleError.INVALID_SIM_SCOPE
        kind == FailureKind.VALIDATION -> RuleError.INVALID_SENDER
        else -> RuleError.SAVE_FAILED
    }

    companion object {
        private val SAMPLE_TIME: Instant = Instant.parse("2026-01-01T09:30:00Z")

        /** Fictional preview built with the same formatter the transport uses. */
        fun sampleText(label: String, includeSim: Boolean, deviceLabel: String, deviceId: DeviceId, zone: ZoneId): String {
            val shownLabel = label.trim().ifEmpty { "Example rule" }.take(64)
            val notice = SafeNotice(
                eventId = EventId("preview"),
                deviceId = deviceId,
                deviceLabel = deviceLabel,
                feature = Feature.SMS_NOTICE,
                occurredAt = SAMPLE_TIME,
                approvedFields = SmsFields(shownLabel, if (includeSim) "SIM 1" else null, includeSim),
                policyVersion = PolicyVersions.SMS_NOTICE,
            )
            return (NoticeFormatter.format(notice, zone) as Outcome.Success).value
        }
    }
}
