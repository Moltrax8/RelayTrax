package com.moltrax.relaytrax.feature.calls

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.domain.CallField
import com.moltrax.relaytrax.domain.CallFields
import com.moltrax.relaytrax.domain.CallKind
import com.moltrax.relaytrax.domain.CapabilityResult
import com.moltrax.relaytrax.domain.DeviceId
import com.moltrax.relaytrax.domain.EventId
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.SafeNotice
import com.moltrax.relaytrax.domain.format.NoticeFormatter
import com.moltrax.relaytrax.domain.policy.CapabilityEvaluator
import com.moltrax.relaytrax.domain.ports.PermissionProbe
import com.moltrax.relaytrax.domain.ports.SettingsStore
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CallSettingsMessage { UNAVAILABLE, SAVED, FAILED }

data class CallSettingsState(
    val capability: CapabilityResult = CapabilityResult.Unknown,
    val contactsReady: Boolean = false,
    val categories: Set<CallKind> = emptySet(),
    val fields: Set<CallField> = setOf(CallField.CATEGORY, CallField.DURATION),
    val message: CallSettingsMessage? = null,
)

/**
 * Call summary settings. Categories are empty until the user opts in, `CATEGORY` cannot be
 * turned off, and nothing can be enabled while the call-log permissions are missing.
 */
class CallSettingsViewModel(
    private val settings: SettingsStore,
    private val probe: PermissionProbe,
) : ViewModel() {

    private val _state = MutableStateFlow(CallSettingsState())
    val state: StateFlow<CallSettingsState> = _state.asStateFlow()

    init {
        viewModelScope.launch { refresh() }
    }

    suspend fun refresh() {
        val current = settings.get()
        val snapshot = probe.snapshot()
        _state.update {
            it.copy(
                capability = CapabilityEvaluator.evaluate(snapshot, Feature.CALL_SUMMARY),
                contactsReady = snapshot.permissions[com.moltrax.relaytrax.domain.PermissionKind.READ_CONTACTS] ==
                    com.moltrax.relaytrax.domain.CapabilityStatus.READY,
                categories = current.callCategories,
                fields = current.callFields,
            )
        }
    }

    suspend fun setCategory(kind: CallKind, enabled: Boolean): Outcome<Unit> {
        refresh()
        if (enabled && _state.value.capability != CapabilityResult.Ready) {
            _state.update { it.copy(message = CallSettingsMessage.UNAVAILABLE) }
            return Outcome.Failure(Failure(FailureKind.PERMISSION_DENIED, "Call permissions are missing"))
        }
        return save { it.copy(callCategories = if (enabled) it.callCategories + kind else it.callCategories - kind) }
    }

    suspend fun setField(field: CallField, enabled: Boolean): Outcome<Unit> {
        if (field == CallField.CATEGORY) {
            return Outcome.Failure(Failure(FailureKind.VALIDATION, "The call type is always included"))
        }
        return save { it.copy(callFields = if (enabled) it.callFields + field else it.callFields - field) }
    }

    /** Fictional call built with the same formatter the transport uses. */
    suspend fun previewText(zone: ZoneId = ZoneId.systemDefault()): String {
        val current = settings.get()
        val selected = current.callFields
        val fields = CallFields(
            kind = CallKind.MISSED,
            durationSeconds = 65,
            contactLabel = "Example contact",
            simLabel = "SIM 1",
            number = "+00 0000 0000",
            includedFields = selected + CallField.CATEGORY,
        )
        val notice = SafeNotice(
            eventId = EventId("preview"),
            deviceId = DeviceId(current.deviceId.value),
            deviceLabel = current.deviceLabel,
            feature = Feature.CALL_SUMMARY,
            occurredAt = Instant.parse("2026-01-01T09:30:00Z"),
            approvedFields = fields,
            policyVersion = PolicyVersions.CALL_NOTICE,
        )
        return (NoticeFormatter.format(notice, zone) as Outcome.Success).value
    }

    private suspend fun save(transform: (com.moltrax.relaytrax.domain.Settings) -> com.moltrax.relaytrax.domain.Settings): Outcome<Unit> =
        when (settings.update { Outcome.Success(transform(it)) }) {
            is Outcome.Success -> {
                refresh()
                _state.update { it.copy(message = CallSettingsMessage.SAVED) }
                Outcome.Success(Unit)
            }
            is Outcome.Failure -> {
                _state.update { it.copy(message = CallSettingsMessage.FAILED) }
                Outcome.Failure(Failure(FailureKind.STORAGE, "Setting was not saved"))
            }
        }
}
