package com.moltrax.relaytrax.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moltrax.relaytrax.domain.Failure
import com.moltrax.relaytrax.domain.FailureKind
import com.moltrax.relaytrax.domain.Feature
import com.moltrax.relaytrax.domain.Limits
import com.moltrax.relaytrax.domain.Outcome
import com.moltrax.relaytrax.domain.PolicyVersions
import com.moltrax.relaytrax.domain.Validation
import com.moltrax.relaytrax.domain.policy.ReadinessPolicy
import com.moltrax.relaytrax.domain.ports.Clock
import com.moltrax.relaytrax.domain.ports.ConsentStore
import com.moltrax.relaytrax.domain.ports.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class OnboardingMessage {
    INVALID_LABEL,
    INVALID_REGION,
    DISCLOSURE_REQUIRED,
    STALE_DISCLOSURE,
    SAVE_FAILED,
}

data class OnboardingState(
    val deviceLabel: String = "",
    val disclosureAccepted: Boolean = false,
    val phoneRegion: String? = null,
    val consents: Map<Feature, Boolean> = emptyMap(),
    val completed: Boolean = false,
    val message: OnboardingMessage? = null,
) {
    /** Completion needs only the recorded disclosure and a valid label, nothing else. */
    val canComplete: Boolean
        get() = disclosureAccepted && OnboardingViewModel.isValidLabel(deviceLabel)
}

/**
 * Onboarding state holder.
 *
 * Disclosure, each feature consent and permissions are separate decisions. Completing setup
 * never enables monitoring and never requires consent, permissions, a token or a recipient.
 */
class OnboardingViewModel(
    private val settings: SettingsStore,
    private val consent: ConsentStore,
    private val clock: Clock,
) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settings.observe().collect { current ->
                _state.update {
                    it.copy(
                        deviceLabel = current.deviceLabel,
                        disclosureAccepted = current.disclosureVersion == PolicyVersions.DISCLOSURE,
                        phoneRegion = current.phoneRegion,
                        completed = current.onboardingCompletedAt != null,
                    )
                }
            }
        }
        viewModelScope.launch { reloadConsents() }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    /** Records the displayed disclosure; stale or future versions are rejected. */
    suspend fun acceptDisclosure(version: Int): Outcome<Unit> {
        if (version != PolicyVersions.DISCLOSURE) return reject(OnboardingMessage.STALE_DISCLOSURE)
        return save(failure = OnboardingMessage.SAVE_FAILED) { it.copy(disclosureVersion = version) }
    }

    suspend fun setDeviceLabel(label: String): Outcome<Unit> {
        val normalized = normalizeLabel(label)
        if (!isValidLabel(normalized)) return reject(OnboardingMessage.INVALID_LABEL)
        return save(failure = OnboardingMessage.SAVE_FAILED) { it.copy(deviceLabel = normalized) }
    }

    suspend fun setPhoneRegion(region: String): Outcome<Unit> {
        val normalized = region.trim().uppercase()
        if (!Validation.isIsoRegion(normalized)) return reject(OnboardingMessage.INVALID_REGION)
        return save(failure = OnboardingMessage.SAVE_FAILED) { it.copy(phoneRegion = normalized) }
    }

    suspend fun setFeatureConsent(feature: Feature, enabled: Boolean): Outcome<Unit> {
        if (settings.get().disclosureVersion != PolicyVersions.DISCLOSURE) {
            return reject(OnboardingMessage.DISCLOSURE_REQUIRED)
        }
        val result = consent.setLocalConsent(
            feature = feature,
            enabled = enabled,
            policyVersion = ReadinessPolicy.currentPolicyVersion(feature),
        )
        return when (result) {
            is Outcome.Failure -> reject(OnboardingMessage.SAVE_FAILED)
            is Outcome.Success -> {
                reloadConsents()
                Outcome.Success(Unit)
            }
        }
    }

    /** Sets the completion time once; monitoring intent is never touched. */
    suspend fun completeOnboarding(): Outcome<Unit> {
        val current = settings.get()
        if (current.disclosureVersion != PolicyVersions.DISCLOSURE) {
            return reject(OnboardingMessage.DISCLOSURE_REQUIRED)
        }
        if (!isValidLabel(current.deviceLabel)) return reject(OnboardingMessage.INVALID_LABEL)
        return save(failure = OnboardingMessage.SAVE_FAILED) {
            it.copy(onboardingCompletedAt = it.onboardingCompletedAt ?: clock.now())
        }
    }

    private suspend fun reloadConsents() {
        val loaded = Feature.entries.associateWith { consent.get(it).enabled }
        _state.update { it.copy(consents = loaded) }
    }

    private suspend fun save(
        failure: OnboardingMessage,
        transform: (com.moltrax.relaytrax.domain.Settings) -> com.moltrax.relaytrax.domain.Settings,
    ): Outcome<Unit> = when (settings.update { Outcome.Success(transform(it)) }) {
        is Outcome.Success -> {
            _state.update { it.copy(message = null) }
            Outcome.Success(Unit)
        }
        is Outcome.Failure -> reject(failure)
    }

    private fun reject(message: OnboardingMessage): Outcome.Failure {
        _state.update { it.copy(message = message) }
        return Outcome.Failure(Failure(FailureKind.VALIDATION, "Setting was not accepted"))
    }

    companion object {
        fun normalizeLabel(label: String): String =
            label.trim().replace(Regex("\\s+"), " ")

        fun isValidLabel(label: String): Boolean =
            label.length in 1..Limits.DEVICE_LABEL_MAX && !Validation.hasControlCharacters(label)
    }
}
